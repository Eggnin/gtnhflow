package com.gtnhflow.platform.ui.adapter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

import net.minecraft.client.Minecraft;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.util.ChatComponentText;

import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsReporter;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.platform.ui.PlayerTool;

/** Trusted local gestures. Preview can read immutable stack values but cannot issue clicks or grants. */
public final class LocalWindowCommand extends CommandBase {
    public interface AutomaticPreview {
        String describe(TargetRef target, ItemKey item, long quantity, List<SlotSnapshot> slots);
    }

    private final Predicate<TargetRef> allowSource;
    private final AutomaticPreview automatic;
    private final Supplier<List<SlotSnapshot>> reserved;
    private final Thread owner = Thread.currentThread();
    private final String name;
    private final WorldPerception world;
    private final Supplier<Optional<BlockPos3>> crosshair;
    private final Supplier<List<SlotSnapshot>> inventory;
    private final Predicate<TargetRef> eligible;
    private final Predicate<TargetRef> grant;
    private final Consumer<TargetRef> revoke;
    private final Consumer<TargetRef> bind;
    private final BiFunction<TargetRef, List<SlotSnapshot>, String> preview;
    private final Function<TargetRef, TaskSnapshot> submit;
    private final Supplier<Optional<TaskSnapshot>> latest;
    private final Supplier<String> details;
    private final Consumer<TaskId> resume;
    private final Consumer<TaskId> cancel;
    private final DiagnosticsReporter diagnostics;
    private final LongSupplier tick;
    private TargetRef selected;
    private List<SlotSnapshot> stacks;

    public LocalWindowCommand(String name, WorldPerception world, Supplier<Optional<BlockPos3>> crosshair,
        Supplier<List<SlotSnapshot>> inventory, Predicate<TargetRef> eligible, Predicate<TargetRef> grant,
        Consumer<TargetRef> revoke, Consumer<TargetRef> bind, BiFunction<TargetRef, List<SlotSnapshot>, String> preview,
        Function<TargetRef, TaskSnapshot> submit, Supplier<Optional<TaskSnapshot>> latest, Supplier<String> details,
        Consumer<TaskId> resume, Consumer<TaskId> cancel, DiagnosticsReporter diagnostics, LongSupplier tick,
        Predicate<TargetRef> allowSource, AutomaticPreview automatic, Supplier<List<SlotSnapshot>> reserved) {
        this.allowSource = allowSource;
        this.automatic = automatic;
        this.reserved = reserved;
        this.name = name;
        this.world = world;
        this.crosshair = crosshair;
        this.inventory = inventory;
        this.eligible = eligible;
        this.grant = grant;
        this.revoke = revoke;
        this.bind = bind;
        this.preview = preview;
        this.submit = submit;
        this.latest = latest;
        this.details = details;
        this.resume = resume;
        this.cancel = cancel;
        this.diagnostics = diagnostics;
        this.tick = tick;
    }

    @Override public String getCommandName() { return name; }
    @Override public String getCommandUsage(ICommandSender sender) {
        return "/" + name + " source [held]（授权取物） | bind（授权设备） | auto 物品ID@元数据 新增量 [允许使用的格号…] | plan 格号… | start | status | resume | cancel | revoke [held]";
    }
    @Override public boolean canCommandSenderUseCommand(ICommandSender sender) {
        return Thread.currentThread() == owner && sender != null && sender == Minecraft.getMinecraft().thePlayer;
    }
    @Override public void processCommand(ICommandSender sender, String[] args) {
        if (canCommandSenderUseCommand(sender)) sender.addChatMessage(new ChatComponentText(execute(args)));
    }

    public List<PlayerTool> tools() {
        List<PlayerTool> controls = new ArrayList<>();
        controls.add(access("绑定设备", "本次允许查看、开窗、取放及临时选中空快捷栏格。", "bind", false));
        String source = "本次允许查看、提取和退回余量。请先检查库存。";
        controls.add(access("连接仓储", source, "source", false));
        controls.add(access("连接手持终端", source, "source", true));
        return Collections.unmodifiableList(controls);
    }

    private PlayerTool access(String label, String description, String verb, boolean held) {
        String[] args = held ? new String[] { verb, "held" } : new String[] { verb };
        return new PlayerTool(held ? "held" : verb, label, description, held ? world::heldStorageTarget : this::pointed,
            expected -> executeAt(expected, args));
    }

    public Optional<TargetRef> pointed() {
        return crosshair.get().flatMap(p -> world.resolveTarget(world.currentDimensionId(), p, null));
    }

    String execute(String... args) {
        return executeAt(null, args);
    }

    private String executeAt(TargetRef expected, String... args) {
        if (Thread.currentThread() != owner || world.currentSessionId() == null) return "请先进入世界";
        String action = args.length == 0 ? "" : args[0];
        try {
            if (args.length == 1 && ("status".equals(action) || "resume".equals(action) || "cancel".equals(action))) {
                TaskSnapshot task = latest.get().orElseThrow(() -> new IllegalStateException("当前会话没有任务"));
                if ("status".equals(action)) return details.get();
                if (task.state() != TaskState.PAUSED) return "只能恢复或取消已暂停的任务";
                trace("resume".equals(action) ? "WINDOW_RESUME" : "WINDOW_CANCEL", DiagSeverity.INFO);
                ("resume".equals(action) ? resume : cancel).accept(task.taskId());
                return details.get();
            }
            TargetRef prior = selected;
            selected = null;
            boolean held = args.length == 2 && "held".equals(args[1]) && ("source".equals(action) || "revoke".equals(action));
            if (args.length == 0 || (!held && args.length != 1 && !"plan".equals(action) && !"auto".equals(action))) return getCommandUsage(null);
            TargetRef ref = (held ? world.heldStorageTarget() : pointed())
                .orElseThrow(() -> new IllegalArgumentException(held ? "请手持已连接的无线终端" : "请对准设备"));
            if (expected != null && !expected.equals(ref)) throw new IllegalStateException("目标已变化，请重新选择");
            switch (action) {
                case "source":
                    trace("WINDOW_SOURCE", DiagSeverity.INFO);
                    if (!allowSource.test(ref)) return "此入口不支持取物或受到区域权限限制";
                    if (held) return "已授权手持无线终端，请打开查看库存后关窗，保持手持直到备料完成";
                    return "已授权从 " + ref.position() + " 取物及退回余量，请先查看库存";
                case "auto":
                    if (args.length < 3 || args.length > 39) return getCommandUsage(null);
                    trace("WINDOW_AUTO_PREVIEW", DiagSeverity.INFO);
                    List<SlotSnapshot> bag = inventory.get();
                    ItemKey item = parseItem(args[1], bag);
                    long quantity = Long.parseLong(args[2]);
                    if (quantity <= 0) throw new IllegalArgumentException("新增量必须为正数");
                    List<SlotSnapshot> permitted = new ArrayList<>();
                    if (args.length > 3) {
                        permitted.addAll(select(args, 3, bag));
                        for (SlotSnapshot row : bag) if (row.presence() == SlotPresence.EMPTY) permitted.add(row);
                    } else permitted.addAll(bag);
                    String description = automatic.describe(ref, item, quantity, Collections.unmodifiableList(permitted));
                    stacks = reserved.get();
                    selected = ref;
                    return ref.position() + "  " + description + "。保持选中格并留一个空快捷栏格，用 /" + name + " start 确认";
                case "bind":
                    trace("WINDOW_BIND", DiagSeverity.INFO);
                    if (!eligible.test(ref) || !grant.test(ref)) return "设备不支持或受到区域权限限制";
                    try {
                        bind.accept(ref);
                    } catch (RuntimeException | LinkageError failure) {
                        revoke.accept(ref);
                        throw failure;
                    }
                    if (expected != null) return "已绑定 " + ref.position() + "，请保持对准设备，返回终端选择物品。";
                    return "已绑定 " + ref.position() + "，允许本次查看、取放及临时选中空格。用 /" + name + " auto 样品格 数量 预览";
                case "revoke":
                    trace("WINDOW_REVOKE", DiagSeverity.INFO);
                    revoke.accept(ref);
                    return "已撤销此设备的临时权限，原有区域规则仍有效";
                case "plan":
                    if (args.length < 2 || args.length > 37) return getCommandUsage(null);
                    trace("WINDOW_PREVIEW", DiagSeverity.INFO);
                    stacks = select(args, 1, inventory.get());
                    String result = preview.apply(ref, stacks);
                    selected = ref;
                    return ref.position() + "  " + describe(stacks) + " → " + result + "。空手对准设备，用 /" + name + " start 确认";
                case "start":
                    if (!ref.equals(prior) || !inventory.get().containsAll(stacks)) return "设备或背包选择失效，请重新预览";
                    trace("WINDOW_START", DiagSeverity.INFO);
                    TaskSnapshot task = submit.apply(ref);
                    return task.state() == TaskState.QUEUED ? "已排队，请保持选中格，Esc 暂停" : details.get();
                default:
                    return getCommandUsage(null);
            }
        } catch (NumberFormatException invalid) {
            trace("WINDOW_BAD_SLOT", DiagSeverity.WARN);
            return "请检查数量、元数据和背包格号（1–36）";
        } catch (IllegalArgumentException | IllegalStateException failure) {
            trace("WINDOW_REFUSED", DiagSeverity.WARN);
            return "未执行，" + failure.getMessage();
        }
    }

    private static ItemKey parseItem(String text, List<SlotSnapshot> bag) {
        if (text.matches("[0-9]+")) {
            int n = Integer.parseInt(text);
            return bag.stream().filter(s -> n >= 1 && n <= 36 && s.slotIndex() == n - 1 && s.presence() == SlotPresence.OCCUPIED)
                .findFirst().flatMap(SlotSnapshot::itemKey).orElseThrow(() -> new IllegalArgumentException("目标样品格为空"));
        }
        int suffix = text.lastIndexOf('@');
        String id = suffix < 0 ? text : text.substring(0, suffix);
        if (id.indexOf(':') <= 0) throw new IllegalArgumentException("请填写物品注册名或目标样品格号");
        return new ItemKey(id, suffix < 0 ? 0 : Integer.parseInt(text.substring(suffix + 1)));
    }

    private static List<SlotSnapshot> select(String[] args, int first, List<SlotSnapshot> bag) {
        Set<Integer> selected = new HashSet<>();
        List<SlotSnapshot> slots = new ArrayList<>();
        for (int i = first; i < args.length; i++) {
            int n = Integer.parseInt(args[i]);
            if (n < 1 || n > 36 || !selected.add(n)) throw new IllegalArgumentException("格号越界或重复");
            slots.add(bag.stream().filter(s -> s.slotIndex() == n - 1 && s.presence() == SlotPresence.OCCUPIED)
                .findFirst().orElseThrow(() -> new IllegalArgumentException("第 " + n + " 格没有可用整堆")));
        }
        return Collections.unmodifiableList(slots);
    }

    private static String describe(List<SlotSnapshot> stacks) {
        List<String> labels = new ArrayList<>();
        for (SlotSnapshot slot : stacks) labels.add("第 " + (slot.slotIndex() + 1) + " 格 " + slot.itemKey().get() + " × " + slot.count());
        return String.join("，", labels);
    }

    private void trace(String code, DiagSeverity severity) {
        diagnostics.record(DiagnosticsEvent.builder(UUID.randomUUID().toString(), "platform-ui", DiagCategory.UI_ACTION, severity)
            .sessionId(world.currentSessionId()).dimensionId(world.currentDimensionId()).clientTick(tick.getAsLong())
            .epochMillis(System.currentTimeMillis()).monotonicNanos(System.nanoTime()).reasonCode(code).message(code).build());
    }
}
