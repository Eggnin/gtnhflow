package com.gtnhflow.feature.storage.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import com.gtnhflow.api.publicapi.id.AsyncRequestVersion;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.FluidWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.api.publicapi.ui.UiCommand;
import com.gtnhflow.api.publicapi.ui.UiEntryKey;
import com.gtnhflow.api.publicapi.ui.UiForm;
import com.gtnhflow.api.publicapi.ui.UiLayout;
import com.gtnhflow.api.publicapi.ui.UiPanelModel;
import com.gtnhflow.api.publicapi.ui.UiViewHandle;

/** Display-only choices. A confirmation sends the exact original identity and evidence, never a list index. */
public final class StoragePage implements UiViewHandle {
    public interface Reader {
        void read(Consumer<StorageWithdrawalRequest> items, Consumer<FluidWithdrawalRequest> fluids);
    }

    private final UiEntryKey key;
    private final Reader reader;
    private final Function<StorageWithdrawalRequest, TaskSnapshot> take;
    private final Function<FluidWithdrawalRequest, TaskSnapshot> fill;
    private final Supplier<String> status;
    private final Consumer<String> rejected;
    private final List<Choice> stock = new ArrayList<>();
    private AsyncRequestVersion version = AsyncRequestVersion.INITIAL;
    private UiPanelModel model;
    private Choice selected;
    private long amount;
    private long draft;
    private int carrier = -1;
    private String message = "";

    public StoragePage(UiEntryKey key, Reader reader, Function<StorageWithdrawalRequest, TaskSnapshot> take,
        Function<FluidWithdrawalRequest, TaskSnapshot> fill, Supplier<String> status, Consumer<String> rejected) {
        this.key = key;
        this.reader = reader;
        this.take = take;
        this.fill = fill;
        this.status = status;
        this.rejected = rejected;
        refresh();
        publish();
    }

    @Override public UiEntryKey entryKey() { return key; }
    @Override public UiPanelModel panel() { return model; }
    @Override public void onDispose() { stock.clear(); selected = null; model = null; }

    private void refresh() {
        stock.clear();
        selected = null;
        reader.read(item -> stock.add(new Choice(item, null)), fluid -> stock.add(new Choice(null, fluid)));
    }

    @Override public void onCommand(UiCommand command) {
        String id = command.commandId();
        message = "";
        try {
            if (id.startsWith("row.")) {
                selected = stock.get(Integer.parseInt(id.substring(4)));
                amount = 0;
                draft = 0;
                carrier = -1;
            } else if ("refresh".equals(id)) {
                amount = 0;
                refresh();
            } else if ("edit".equals(id)) {
                draft = amount;
                amount = 0;
            } else if ("review".equals(id) && selected != null && amount == 0) {
                long requested = Long.parseLong(command.arguments().get("count"));
                int slot = Integer.parseInt(command.arguments().getOrDefault("slot", "0"));
                if (requested < 1 || requested > selected.available() || slot < 0 || slot > 9
                    || (selected.fluid != null && requested % 1000 != 0)) {
                    throw new IllegalArgumentException("请检查数量和空容器所在的快捷栏格");
                }
                amount = requested;
                carrier = slot - 1;
            } else if ("confirm".equals(id) && selected != null && amount > 0) {
                Choice choice = selected;
                long quantity = amount;
                amount = 0;
                selected = null;
                TaskSnapshot result = choice.item != null
                    ? take.apply(new StorageWithdrawalRequest(choice.item.targetRef(), choice.item.stamp(),
                        choice.item.itemKey(), quantity))
                    : fill.apply(new FluidWithdrawalRequest(choice.fluid.targetRef(), choice.fluid.stamp(),
                        choice.fluid.fluidKey(), quantity, carrier));
                stock.clear();
                message = result.state() == TaskState.QUEUED ? "已加入队列。关闭面板后开始，Esc 会暂停。"
                    : "未能排队 · " + result.terminalReasonCode().orElse(result.state().name());
            }
        } catch (IllegalArgumentException | IllegalStateException failure) {
            amount = 0;
            message = "未执行 · " + failure.getMessage();
            rejected.accept("STORAGE_FORM_REFUSED");
        }
        publish();
    }

    private void publish() {
        List<UiForm.Row> rows = new ArrayList<>(stock.size());
        for (int i = 0; i < stock.size(); i++) {
            Choice choice = stock.get(i);
            rows.add(new UiForm.Row("row." + i, choice.name(), choice.location(), choice.available() + choice.unit(),
                choice.item == null ? null : choice.item.itemKey(), selected == choice));
        }
        List<String> text = new ArrayList<>();
        List<UiForm.Counter> counters = new ArrayList<>();
        Map<String, String> buttons = new LinkedHashMap<>();
        if (!message.isEmpty()) text.add(message);
        if (amount == 0) buttons.put("refresh", "刷新库存");
        if (selected == null) {
            String previous = status.get();
            if (!previous.isEmpty()) text.add(previous);
            text.add(stock.isEmpty() ? "在「设备」中连接仓储，再刷新库存。" : "选择一项库存，核对来源后填写数量。");
            text.add("观察到的数量仅供选择，实际入包以回执为准。");
        } else {
            text.add("来源  " + selected.location());
            if (amount > 0) {
                text.add("标识  " + selected.name());
                text.add("本次  " + amount + selected.unit());
                if (selected.fluid != null) text.add(carrier < 0 ? "使用手持空容器" : "空容器在快捷栏第 " + (carrier + 1) + " 格");
                buttons.put("edit", "修改");
                buttons.put("confirm", selected.item != null ? "确认取出" : "确认装液");
            } else {
                text.add(selected.evidence());
                long step = selected.item != null ? 1 : 1000;
                if (selected.available() >= step) {
                    counters.add(new UiForm.Counter("count", selected.item != null ? "数量" : "毫桶", Math.max(draft, step), step,
                        selected.available(), step));
                    if (selected.fluid != null) {
                        counters.add(new UiForm.Counter("slot", "空容器", carrier + 1, 0, 9, 1));
                        text.add("0 为手持，1–9 为快捷栏格号。");
                    }
                    buttons.put("review", selected.item != null ? "取出" : "装液");
                } else text.add("不足 1000 mB，无法装满一份。");
            }
        }
        UiForm form = new UiForm("可选库存", "暂无库存，请授权并刷新", amount > 0 ? "核对请求" : "提取详情",
            rows, counters, amount > 0);
        version = version.next();
        model = new UiPanelModel(version, text, buttons, UiLayout.empty(), form);
    }

    private static final class Choice {
        final StorageWithdrawalRequest item;
        final FluidWithdrawalRequest fluid;

        Choice(StorageWithdrawalRequest item, FluidWithdrawalRequest fluid) {
            this.item = item;
            this.fluid = fluid;
        }

        String name() { return item != null ? item.itemKey().toString() : fluid.fluidKey().toString(); }
        long available() { return item != null ? item.quantity() : fluid.amountMb(); }
        String unit() { return item != null ? " 个" : " mB"; }
        String evidence() {
            TelemetrySource source = item != null ? item.stamp().telemetrySource() : fluid.stamp().telemetrySource();
            String name = source == TelemetrySource.HOLO_CACHE ? "库存缓存" : "客户端观察";
            return name + " · 实收以入包为准";
        }
        String location() {
            TargetRef target = item != null ? item.targetRef() : fluid.targetRef();
            return "storage.portable".equals(target.resourceKey().namespace()) ? "手持无线终端"
                : target.position() + target.endpointId().map(id -> " " + id).orElse("");
        }
    }
}
