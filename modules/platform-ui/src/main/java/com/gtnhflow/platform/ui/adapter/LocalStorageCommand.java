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

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsReporter;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.FluidWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.StoragePort;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.platform.ui.PlayerTool;

/** Trusted local player input. No raw chat text, mutable game stacks or execution ports are retained. */
public final class LocalStorageCommand extends CommandBase {

    private final Thread owner = Thread.currentThread();
    private final WorldPerception world;
    private final Supplier<Optional<BlockPos3>> crosshair;
    private final Predicate<TargetRef> eligible;
    private final Predicate<TargetRef> grant;
    private final Consumer<TargetRef> revoke;
    private final Function<StorageWithdrawalRequest, TaskSnapshot> submit;
    private final Function<FluidWithdrawalRequest, TaskSnapshot> fill;
    private final Supplier<String> unit;
    private final Supplier<Optional<TaskSnapshot>> latest;
    private final LongSupplier delivered;
    private final Consumer<TaskId> resume;
    private final Consumer<TaskId> cancel;
    private final DiagnosticsReporter diagnostics;
    private final LongSupplier tick;
    private final Map<Integer, StorageWithdrawalRequest> choices = new LinkedHashMap<>();
    private final Map<Integer, FluidWithdrawalRequest> fluids = new LinkedHashMap<>();
    private int nextChoice;

    public LocalStorageCommand(WorldPerception world, Supplier<Optional<BlockPos3>> crosshair,
        Predicate<TargetRef> eligible, Predicate<TargetRef> grant, Consumer<TargetRef> revoke,
        Function<StorageWithdrawalRequest, TaskSnapshot> submit, Function<FluidWithdrawalRequest, TaskSnapshot> fill,
        Supplier<String> unit, Supplier<Optional<TaskSnapshot>> latest, LongSupplier delivered, Consumer<TaskId> resume,
        Consumer<TaskId> cancel, DiagnosticsReporter diagnostics, LongSupplier tick) {
        this.world = world;
        this.crosshair = crosshair;
        this.eligible = eligible;
        this.grant = grant;
        this.revoke = revoke;
        this.submit = submit;
        this.fill = fill;
        this.unit = unit;
        this.latest = latest;
        this.delivered = delivered;
        this.resume = resume;
        this.cancel = cancel;
        this.diagnostics = diagnostics;
        this.tick = tick;
    }

    @Override
    public String getCommandName() {
        return "flowtake";
    }

    @Override
    public String getCommandUsage(ICommandSender sender) {
        return "/flowtake allow 或 revoke [held 或盖板面 0–5] | list [页码] | take 编号 数量 | fill 编号 毫桶 [空容器快捷栏 1–9] | status | resume | cancel";
    }

    @Override
    public boolean canCommandSenderUseCommand(ICommandSender sender) {
        return Thread.currentThread() == owner && sender != null && sender == Minecraft.getMinecraft().thePlayer;
    }

    @Override
    public void processCommand(ICommandSender sender, String[] args) {
        if (!canCommandSenderUseCommand(sender)) return;
        for (String message : execute(args)) sender.addChatMessage(new ChatComponentText(message));
    }

    public List<PlayerTool> tools() {
        List<PlayerTool> controls = new ArrayList<>();
        controls.add(access("连接仓储", null));
        controls.add(access("连接手持终端", "held"));
        for (int face = 0; face < 6; face++) {
            controls.add(access("连接盖板 · 面 " + face, Integer.toString(face)));
        }
        return Collections.unmodifiableList(controls);
    }

    private PlayerTool access(String label, String endpoint) {
        String[] args = endpoint == null ? new String[] { "allow" } : new String[] { "allow", endpoint };
        String id = endpoint == null ? "source" : "held".equals(endpoint) ? "held" : "face." + endpoint;
        return new PlayerTool(id, label, "本次允许查看、打开、提取和退回余量。大箱两半需要分别授权。",
            () -> target(endpoint),
            expected -> String.join(" ", executeAt(expected, args)));
    }

    private Optional<TargetRef> target(String endpoint) {
        if ("held".equals(endpoint)) return world.heldStorageTarget();
        return crosshair.get().flatMap(pos -> world.resolveTarget(world.currentDimensionId(), pos,
            endpoint == null ? null : "gt_cover_side_" + endpoint));
    }

    List<String> execute(String... args) {
        return executeAt(null, args);
    }

    private List<String> executeAt(TargetRef expected, String... args) {
        if (Thread.currentThread() != owner || world.currentSessionId() == null) return line("请先进入世界");
        String action = args.length == 0 ? "" : args[0];
        try {
            switch (action) {
                case "allow":
                case "revoke":
                    if (args.length > 2) break;
                    boolean held = args.length == 2 && "held".equals(args[1]);
                    if (!held && args.length == 2 && !args[1].matches("[0-5]")) break;
                    TargetRef ref = target(args.length == 2 ? args[1] : null)
                        .orElseThrow(() -> new IllegalArgumentException(held ? "请手持已绑定的无线终端" : "请对准要使用的存储方块"));
                    if (expected != null && !expected.equals(ref)) throw new IllegalStateException("目标已变化，请重新选择");
                    choices.clear();
                    fluids.clear();
                    if ("revoke".equals(action)) {
                        revoke.accept(ref);
                        return line("已撤销此处的本次授权，原有区域规则仍然有效");
                    }
                    if (!eligible.test(ref) || !grant.test(ref)) {
                        return line("未识别此存储入口或受到区域权限限制");
                    }
                    if (expected != null) {
                        return line("已连接 " + label(ref) + "。大箱两半分别授权。终端请先打开查看，再回仓库刷新库存。");
                    }
                    if (world.storagePort(ref)
                        .map(p -> p.kind() == StoragePort.Kind.CHEST)
                        .orElse(false)) {
                        return line("已授权 " + label(ref) + "。大箱两半分别授权。等库存显示后用 /flowtake list，取物时请空手并保持箱子空闲。");
                    }
                    return line("本次允许查看和提取 " + label(ref) + "，拆堆时可放回余量。大箱两半分别授权。终端请先打开查看，再用 /flowtake list");
                case "list":
                    if (args.length > 2) break;
                    trace("STORAGE_LIST", DiagSeverity.INFO);
                    return page(args.length == 2 ? Integer.parseInt(args[1]) : 1);
                case "take":
                    if (args.length != 3) break;
                    StorageWithdrawalRequest option = choices.get(Integer.parseInt(args[1]));
                    if (option == null) throw new IllegalArgumentException("编号已失效，请用 /flowtake list 重新查看");
                    long quantity = Long.parseLong(args[2]);
                    if (quantity <= 0 || quantity > option.quantity())
                        throw new IllegalArgumentException("请填写库存范围内的正数");
                    trace("STORAGE_TAKE", DiagSeverity.INFO);
                    TaskSnapshot submitted = submit.apply(
                        new StorageWithdrawalRequest(option.targetRef(), option.stamp(), option.itemKey(), quantity));
                    choices.clear();
                    fluids.clear();
                    return line(
                        submitted.state() == TaskState.QUEUED ? "已排队取出 " + quantity + " 个，Esc 可暂停"
                            : "未排队 " + submitted.terminalReasonCode()
                                .orElse(
                                    submitted.state()
                                        .name()));
                case "fill":
                    if (args.length != 3 && args.length != 4) break;
                    int carrier = args.length == 4 ? Integer.parseInt(args[3]) - 1 : -1;
                    if (args.length == 4 && (carrier < 0 || carrier > 8)) return line("空容器快捷栏位置应为 1 至 9");
                    FluidWithdrawalRequest selected = fluids.get(Integer.parseInt(args[1]));
                    if (selected == null) throw new IllegalArgumentException("请选择列表中的流体编号");
                    long amount = Long.parseLong(args[2]);
                    if (amount <= 0 || amount > selected.amountMb()) throw new IllegalArgumentException("流体数量超出库存");
                    trace("STORAGE_FILL", DiagSeverity.INFO);
                    TaskSnapshot filling = fill.apply(
                        new FluidWithdrawalRequest(
                            selected.targetRef(),
                            selected.stamp(),
                            selected.fluidKey(),
                            amount,
                            carrier));
                    choices.clear();
                    fluids.clear();
                    return line(
                        filling.state() == TaskState.QUEUED ? "已排队取液 " + amount + " mB，Esc 可暂停" : describe(filling));
                case "status":
                case "resume":
                case "cancel":
                    if (args.length != 1) break;
                    TaskSnapshot task = latest.get()
                        .orElseThrow(() -> new IllegalArgumentException("没有取物任务"));
                    if ("status".equals(action)) {
                        return line("已核对入包 " + delivered.getAsLong() + " " + unit.get() + "，" + describe(task));
                    }
                    if (task.state() != TaskState.PAUSED) return line("只能恢复或取消已暂停的任务");
                    boolean continuing = "resume".equals(action);
                    trace(continuing ? "STORAGE_RESUME" : "STORAGE_CANCEL", DiagSeverity.INFO);
                    (continuing ? resume : cancel).accept(task.taskId());
                    return line(
                        describe(
                            latest.get()
                                .orElse(task)));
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

    /** Both input paths use exactly the same read-only selection, without changing chat list IDs. */
    public void visitChoices(Consumer<StorageWithdrawalRequest> items, Consumer<FluidWithdrawalRequest> liquids) {
        if (Thread.currentThread() != owner || world.currentSessionId() == null) {
            throw new IllegalStateException("请先进入世界");
        }
        for (ContainerInventorySnapshot view : world.knownInventories(world.currentDimensionId())) {
            if (!eligible.test(view.targetRef()) || view.stamp()
                .telemetrySource() == TelemetrySource.CONTAINER_SYNC
                || !world.evaluateSpatialAccess(view.targetRef(), AccessCapability.OPEN)
                    .allowed()
                || !world.evaluateSpatialAccess(view.targetRef(), AccessCapability.EXTRACT)
                    .allowed())
                continue;
            Map<ItemKey, Long> counts = new LinkedHashMap<>();
            for (SlotSnapshot slot : view.itemSlots()) {
                if (slot.count() > 0) slot.itemKey()
                    .ifPresent(
                        key -> counts
                            .merge(key, slot.count(), (a, b) -> Long.MAX_VALUE - a < b ? Long.MAX_VALUE : a + b));
            }
            counts.forEach(
                (key, count) -> items.accept(new StorageWithdrawalRequest(view.targetRef(), view.stamp(), key, count)));
            for (FluidSlotSnapshot tank : view.fluidSlots()) {
                if (tank.amountMb() > 0) tank.fluidKey()
                    .ifPresent(
                        key -> liquids
                            .accept(new FluidWithdrawalRequest(view.targetRef(), view.stamp(), key, tank.amountMb())));
            }
        }
    }

    private List<String> page(int page) {
        choices.clear();
        fluids.clear();
        List<StorageWithdrawalRequest> rows = new ArrayList<>();
        List<FluidWithdrawalRequest> liquids = new ArrayList<>();
        visitChoices(rows::add, liquids::add);
        int total = rows.size() + liquids.size();
        if (total == 0) return line("没有可选库存。对准来源用 /flowtake allow，手持终端用 /flowtake allow held");
        int pages = 1 + (total - 1) / 8;
        if (page < 1 || page > pages) return line("页码范围 1 至 " + pages);
        List<String> lines = new ArrayList<>();
        lines.add("第 " + page + "/" + pages + " 页。物品用 /flowtake take 编号 数量，流体用 /flowtake fill 编号 毫桶 [终端空容器快捷栏 1–9]");
        for (int i = (page - 1) * 8; i < Math.min(page * 8, total); i++) {
            if (i >= rows.size()) {
                FluidWithdrawalRequest row = liquids.get(i - rows.size());
                fluids.put(++nextChoice, row);
                lines.add(
                    "#" + nextChoice
                        + " "
                        + row.fluidKey()
                            .registryName()
                        + " "
                        + row.amountMb()
                        + " mB "
                        + label(row.targetRef()));
                continue;
            }
            StorageWithdrawalRequest row = rows.get(i);
            choices.put(++nextChoice, row);
            lines.add("#" + nextChoice + " " + row.itemKey() + " × " + row.quantity() + " " + label(row.targetRef()));
        }
        return lines;
    }

    private static String label(TargetRef target) {
        if ("storage.portable".equals(
            target.resourceKey()
                .namespace()))
            return "手持无线终端";
        return target.position() + target.endpointId()
            .map(value -> " " + value)
            .orElse("");
    }

    private static String describe(TaskSnapshot task) {
        switch (task.state()) {
            case PAUSED:
                return "已暂停，手动恢复前请先检查临时持物";
            case RECONCILING:
                return "上次操作结果未知，请核对箱子、背包和临时持物";
            case SUCCEEDED:
                return "取物完成";
            case CANCELLED:
                return "已取消";
            case FAILED:
                String reason = task.terminalReasonCode()
                    .orElse("");
                if (reason.contains("UNVERIFIED_PROTOCOL_PATH")) return "无法核实来源或窗口归属，已停止。请检查手持物和箱子是否空闲";
                if (reason.contains("INVENTORY_FULL")) return "背包没有可用空间，已停止";
                if (reason.contains("PROTECTED_STACK")) return "取物可能改变快捷栏已有物品，已停止";
                if (reason.contains("WINDOW_CHANGED")) return "当前窗口已变化，已停止";
                return "已停止 " + reason;
            default:
                return "任务进行中";
        }
    }

    private void trace(String code, DiagSeverity severity) {
        diagnostics.record(
            DiagnosticsEvent.builder(
                UUID.randomUUID()
                    .toString(),
                "platform-ui",
                DiagCategory.UI_ACTION,
                severity)
                .sessionId(world.currentSessionId())
                .dimensionId(world.currentDimensionId())
                .clientTick(tick.getAsLong())
                .epochMillis(System.currentTimeMillis())
                .monotonicNanos(System.nanoTime())
                .reasonCode(code)
                .message(code)
                .build());
    }

    private static List<String> line(String message) {
        return Collections.singletonList(message);
    }
}
