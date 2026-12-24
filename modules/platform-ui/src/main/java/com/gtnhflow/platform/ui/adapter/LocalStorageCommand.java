package com.gtnhflow.platform.ui.adapter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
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
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsReporter;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;

/** Trusted local player input. No raw chat text, mutable game stacks or execution ports are retained. */
public final class LocalStorageCommand extends CommandBase {

    private final Thread owner = Thread.currentThread();
    private final WorldPerception world;
    private final Supplier<Optional<BlockPos3>> crosshair;
    private final Predicate<TargetRef> eligible;
    private final Predicate<TargetRef> grant;
    private final Consumer<TargetRef> revoke;
    private final Function<StorageWithdrawalRequest, TaskSnapshot> submit;
    private final Supplier<Optional<TaskSnapshot>> latest;
    private final LongSupplier delivered;
    private final Consumer<TaskId> resume;
    private final Consumer<TaskId> cancel;
    private final DiagnosticsReporter diagnostics;
    private final LongSupplier tick;
    private final Map<Integer, StorageWithdrawalRequest> choices = new LinkedHashMap<>();
    private int nextChoice;

    public LocalStorageCommand(WorldPerception world, Supplier<Optional<BlockPos3>> crosshair,
        Predicate<TargetRef> eligible, Predicate<TargetRef> grant, Consumer<TargetRef> revoke,
        Function<StorageWithdrawalRequest, TaskSnapshot> submit, Supplier<Optional<TaskSnapshot>> latest,
        LongSupplier delivered, Consumer<TaskId> resume, Consumer<TaskId> cancel,
        DiagnosticsReporter diagnostics, LongSupplier tick) {
        this.world = world;
        this.crosshair = crosshair;
        this.eligible = eligible;
        this.grant = grant;
        this.revoke = revoke;
        this.submit = submit;
        this.latest = latest;
        this.delivered = delivered;
        this.resume = resume;
        this.cancel = cancel;
        this.diagnostics = diagnostics;
        this.tick = tick;
    }

    @Override public String getCommandName() { return "flowtake"; }
    @Override public String getCommandUsage(ICommandSender sender) {
        return "/flowtake allow | revoke | list [页码] | take 编号 数量 | status | resume | cancel";
    }

    @Override public boolean canCommandSenderUseCommand(ICommandSender sender) {
        return Thread.currentThread() == owner && sender != null && sender == Minecraft.getMinecraft().thePlayer;
    }

    @Override public void processCommand(ICommandSender sender, String[] args) {
        if (!canCommandSenderUseCommand(sender)) return;
        for (String message : execute(args)) sender.addChatMessage(new ChatComponentText(message));
    }

    List<String> execute(String... args) {
        if (Thread.currentThread() != owner || world.currentSessionId() == null) return line("请先进入世界");
        String action = args.length == 0 ? "" : args[0];
        try {
            switch (action) {
                case "allow":
                case "revoke":
                    if (args.length != 1) break;
                    TargetRef ref = crosshair.get().flatMap(pos -> world.resolveTarget(world.currentDimensionId(), pos, null))
                        .orElseThrow(() -> new IllegalArgumentException("请将准星对准要使用的箱子"));
                    choices.clear();
                    if ("revoke".equals(action)) {
                        revoke.accept(ref);
                        return line("已撤销此处的本次授权，原有区域规则仍然有效");
                    }
                    if (!eligible.test(ref) || !grant.test(ref)) {
                        return line("该箱体不支持自动取物或受到区域权限限制");
                    }
                    return line("本次允许查看、开箱、取出和原槽放回 " + ref.position()
                        + "。请打开箱子查看库存，关闭后用 /flowtake list");
                case "list":
                    if (args.length > 2) break;
                    trace("STORAGE_LIST", DiagSeverity.INFO);
                    return page(args.length == 2 ? Integer.parseInt(args[1]) : 1);
                case "take":
                    if (args.length != 3) break;
                    StorageWithdrawalRequest option = choices.get(Integer.parseInt(args[1]));
                    if (option == null) throw new IllegalArgumentException("编号已失效，请用 /flowtake list 重新查看");
                    long quantity = Long.parseLong(args[2]);
                    if (quantity <= 0 || quantity > option.quantity()) throw new IllegalArgumentException("请填写库存范围内的正数");
                    trace("STORAGE_TAKE", DiagSeverity.INFO);
                    TaskSnapshot submitted = submit.apply(new StorageWithdrawalRequest(option.targetRef(),
                        option.stamp(), option.itemKey(), quantity));
                    choices.clear();
                    return line(submitted.state() == TaskState.QUEUED ? "已排队取出 " + quantity + " 个，Esc 可暂停"
                        : "未排队 " + submitted.terminalReasonCode().orElse(submitted.state().name()));
                case "status":
                case "resume":
                case "cancel":
                    if (args.length != 1) break;
                    TaskSnapshot task = latest.get().orElseThrow(() -> new IllegalArgumentException("没有取物任务"));
                    if ("status".equals(action)) {
                        return line("已核对入包 " + delivered.getAsLong() + " 个，" + describe(task));
                    }
                    if (task.state() != TaskState.PAUSED) return line("只能恢复或取消已暂停的任务");
                    boolean continuing = "resume".equals(action);
                    trace(continuing ? "STORAGE_RESUME" : "STORAGE_CANCEL", DiagSeverity.INFO);
                    (continuing ? resume : cancel).accept(task.taskId());
                    return line(describe(latest.get().orElse(task)));
                default:
                    break;
            }
        } catch (NumberFormatException ex) {
            trace("STORAGE_BAD_NUMBER", DiagSeverity.WARN);
            return line("编号、页码和数量请填写正整数");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            trace("STORAGE_REQUEST_REJECTED", DiagSeverity.WARN);
            return line(ex.getMessage());
        }
        return line(getCommandUsage(null));
    }

    private List<String> page(int page) {
        choices.clear();
        List<StorageWithdrawalRequest> rows = new ArrayList<>();
        for (ContainerInventorySnapshot view : world.knownInventories(world.currentDimensionId())) {
            if (!eligible.test(view.targetRef()) || view.stamp().telemetrySource() == TelemetrySource.CONTAINER_SYNC
                || !world.evaluateSpatialAccess(view.targetRef(), AccessCapability.OPEN).allowed()
                || !world.evaluateSpatialAccess(view.targetRef(), AccessCapability.EXTRACT).allowed()) continue;
            Map<ItemKey, Long> counts = new LinkedHashMap<>();
            for (SlotSnapshot slot : view.itemSlots()) {
                if (slot.count() > 0) slot.itemKey().ifPresent(key -> counts.merge(key, slot.count(), Math::addExact));
            }
            counts.forEach((key, count) -> rows.add(new StorageWithdrawalRequest(view.targetRef(), view.stamp(), key, count)));
        }
        if (rows.isEmpty()) return line("没有可选库存。先对准铁箱用 /flowtake allow，再打开箱子查看");
        int pages = 1 + (rows.size() - 1) / 8;
        if (page < 1 || page > pages) return line("页码范围 1 至 " + pages);
        List<String> lines = new ArrayList<>();
        lines.add("第 " + page + "/" + pages + " 页。空手使用 /flowtake take 编号 数量");
        for (int i = (page - 1) * 8; i < Math.min(page * 8, rows.size()); i++) {
            StorageWithdrawalRequest row = rows.get(i);
            choices.put(++nextChoice, row);
            lines.add("#" + nextChoice + " " + row.itemKey() + " × " + row.quantity() + " " + row.targetRef().position());
        }
        return lines;
    }

    private static String describe(TaskSnapshot task) {
        switch (task.state()) {
            case PAUSED: return "已暂停，手动恢复前请先检查临时持物";
            case RECONCILING: return "上次操作结果未知，请核对箱子、背包和临时持物";
            case SUCCEEDED: return "取物完成";
            case CANCELLED: return "已取消";
            case FAILED: return "已停止 " + task.terminalReasonCode().orElse("");
            default: return "任务进行中";
        }
    }

    private void trace(String code, DiagSeverity severity) {
        diagnostics.record(DiagnosticsEvent.builder(UUID.randomUUID().toString(), "platform-ui", DiagCategory.UI_ACTION, severity)
            .sessionId(world.currentSessionId()).dimensionId(world.currentDimensionId()).clientTick(tick.getAsLong())
            .epochMillis(System.currentTimeMillis()).monotonicNanos(System.nanoTime()).reasonCode(code).message(code).build());
    }

    private static List<String> line(String message) { return Collections.singletonList(message); }
}
