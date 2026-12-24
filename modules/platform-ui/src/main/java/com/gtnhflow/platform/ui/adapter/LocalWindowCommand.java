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
import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;

/** Trusted local gestures for one physical window. Only immutable selected stacks reach the plugin. */
public final class LocalWindowCommand extends CommandBase {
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
        Consumer<TaskId> resume, Consumer<TaskId> cancel, DiagnosticsReporter diagnostics, LongSupplier tick) {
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
        return "/" + name + " bind（本次允许查看、开窗和取放） | plan 背包格号…（快捷栏 1–9） | start | status | resume | cancel | revoke";
    }
    @Override public boolean canCommandSenderUseCommand(ICommandSender sender) {
        return Thread.currentThread() == owner && sender != null && sender == Minecraft.getMinecraft().thePlayer;
    }
    @Override public void processCommand(ICommandSender sender, String[] args) {
        if (canCommandSenderUseCommand(sender)) sender.addChatMessage(new ChatComponentText(execute(args)));
    }

    String execute(String... args) {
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
            if (args.length == 0 || (args.length != 1 && !"plan".equals(action))) return getCommandUsage(null);
            TargetRef ref = crosshair.get().flatMap(p -> world.resolveTarget(world.currentDimensionId(), p, null))
                .orElseThrow(() -> new IllegalArgumentException("请对准设备"));
            switch (action) {
                case "bind":
                    trace("WINDOW_BIND", DiagSeverity.INFO);
                    if (!eligible.test(ref) || !grant.test(ref)) return "设备不支持或受到区域权限限制";
                    try {
                        bind.accept(ref);
                    } catch (RuntimeException | LinkageError failure) {
                        revoke.accept(ref);
                        throw failure;
                    }
                    return "已绑定 " + ref.position() + "，本次会话允许查看、开窗和取放。用 /" + name + " plan 格号 预览";
                case "revoke":
                    trace("WINDOW_REVOKE", DiagSeverity.INFO);
                    revoke.accept(ref);
                    return "已撤销此设备的临时权限，原有区域规则仍有效";
                case "plan":
                    if (args.length < 2 || args.length > 37) return getCommandUsage(null);
                    trace("WINDOW_PREVIEW", DiagSeverity.INFO);
                    stacks = select(args, inventory.get());
                    String result = preview.apply(ref, stacks);
                    selected = ref;
                    return ref.position() + "  " + describe(stacks) + " → " + result + "。空手对准设备，用 /" + name + " start 确认";
                case "start":
                    if (!ref.equals(prior) || !inventory.get().containsAll(stacks)) return "设备或背包选择失效，请重新预览";
                    trace("WINDOW_START", DiagSeverity.INFO);
                    TaskSnapshot task = submit.apply(ref);
                    return task.state() == TaskState.QUEUED ? "已排队，请保持空手对准设备，Esc 暂停" : details.get();
                default:
                    return getCommandUsage(null);
            }
        } catch (NumberFormatException invalid) {
            trace("WINDOW_BAD_SLOT", DiagSeverity.WARN);
            return "请使用 1–36 的背包格号";
        } catch (IllegalArgumentException | IllegalStateException failure) {
            trace("WINDOW_REFUSED", DiagSeverity.WARN);
            return "未执行，" + failure.getMessage();
        }
    }

    private static List<SlotSnapshot> select(String[] args, List<SlotSnapshot> bag) {
        Set<Integer> selected = new HashSet<>();
        List<SlotSnapshot> slots = new ArrayList<>();
        for (int i = 1; i < args.length; i++) {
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
