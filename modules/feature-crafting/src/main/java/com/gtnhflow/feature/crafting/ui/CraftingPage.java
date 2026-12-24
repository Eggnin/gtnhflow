package com.gtnhflow.feature.crafting.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

import com.gtnhflow.api.publicapi.id.AsyncRequestVersion;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.api.publicapi.ui.UiCell;
import com.gtnhflow.api.publicapi.ui.UiCommand;
import com.gtnhflow.api.publicapi.ui.UiEntryKey;
import com.gtnhflow.api.publicapi.ui.UiForm;
import com.gtnhflow.api.publicapi.ui.UiLayout;
import com.gtnhflow.api.publicapi.ui.UiPanelModel;
import com.gtnhflow.api.publicapi.ui.UiViewHandle;
import com.gtnhflow.api.publicapi.ui.UiWorkspace;
import com.gtnhflow.feature.crafting.core.planner.RecipeBreakdown;

/** A local draft, owned only by this mount. A catalog drop changes the target but never starts a job. */
public final class CraftingPage implements UiViewHandle {
    public interface Orders {
        Map<ItemKey, Long> stock();
        RecipeBreakdown inspect(ItemKey target, long amount, List<SlotSnapshot> permitted, Map<ItemKey, Long> stock);
        Review preview(ItemKey target, long amount, List<SlotSnapshot> selection);
        TaskSnapshot confirm();
        void discard();
    }

    public static final class Review {
        final List<String> description;
        final UiLayout diagram;

        public Review(List<String> lines, SlotSnapshot output, List<SlotSnapshot> inputs) {
            description = Collections.unmodifiableList(new ArrayList<>(lines));
            List<UiCell> cells = new ArrayList<>();
            cells.add(UiCell.item(output.itemKey().get().toString(), output));
            for (SlotSnapshot input : inputs) cells.add(UiCell.item(input.itemKey().get().toString(), input));
            int[] parents = new int[cells.size()];
            parents[0] = -1;
            diagram = UiLayout.tree(UiLayout.Direction.DOWN, cells, parents);
        }
    }

    private final UiEntryKey key;
    private final Supplier<List<SlotSnapshot>> inventory;
    private final Orders orders;
    private final Supplier<String> status;
    private final Consumer<String> rejected;
    private final Set<SlotSnapshot> chosen = new LinkedHashSet<>();
    private final List<SlotSnapshot> bag = new ArrayList<>();
    private AsyncRequestVersion version = AsyncRequestVersion.INITIAL;
    private UiPanelModel model;
    private ItemKey product;
    private boolean whole, pickingInputs, warehouse;
    private Map<ItemKey, Long> stock = Collections.emptyMap();
    private List<ItemKey> keys = Collections.emptyList();
    private RecipeBreakdown inspection;
    private Review review;
    private long count = 1;
    private String message = "";

    public CraftingPage(UiEntryKey key, Supplier<List<SlotSnapshot>> inventory, Orders orders, Supplier<String> status,
        Consumer<String> rejected) {
        this.key = key;
        this.inventory = inventory;
        this.orders = orders;
        this.status = status;
        this.rejected = rejected;
        reload();
        warehouse = !keys.isEmpty();
        publish();
    }

    @Override public UiEntryKey entryKey() { return key; }
    @Override public UiPanelModel panel() { return model; }

    @Override public void onDispose() {
        orders.discard();
        chosen.clear();
        bag.clear();
        model = null;
    }

    private void reload() {
        chosen.clear();
        bag.clear();
        bag.addAll(inventory.get());
        stock = orders.stock();
        keys = new ArrayList<>(stock.keySet());
    }

    private List<SlotSnapshot> permitted() {
        List<SlotSnapshot> selection = new ArrayList<>();
        for (SlotSnapshot row : bag) {
            if (chosen.contains(row) || (!whole && (chosen.isEmpty() || row.presence() == SlotPresence.EMPTY))) {
                selection.add(row);
            }
        }
        return Collections.unmodifiableList(selection);
    }

    @Override public void onCommand(UiCommand command) {
        String id = command.commandId();
        message = "";
        try {
            if (command.arguments().containsKey("count")) {
                long next = Long.parseLong(command.arguments().get("count"));
                if (next <= 0) throw new IllegalArgumentException("新增量必须为正数");
                if (next != count) inspection = null;
                count = next;
            }
            if ("confirm".equals(id) && review != null) {
                review = null;
                inspection = null;
                TaskSnapshot result = orders.confirm();
                message = result.state() == TaskState.QUEUED ? "已排队，关闭面板后开工。"
                    : "未能排队 · " + result.terminalReasonCode().orElse(result.state().name());
            } else if ("edit".equals(id)) {
                review = null;
                orders.discard();
            } else if ("refresh".equals(id)) {
                reload();
            } else if ("source".equals(id)) {
                warehouse = !warehouse;
            } else if ("mode".equals(id)) {
                whole = !whole;
                warehouse = false;
                pickingInputs = false;
                chosen.clear();
            } else if ("inputs".equals(id)) {
                warehouse = false;
                pickingInputs = !pickingInputs;
            } else if ("target".equals(id) && command.itemDrop().isPresent()) {
                select(command.itemDrop().get().item());
            } else if (id.startsWith("stock.")) {
                select(keys.get(Integer.parseInt(id.substring(6))));
            } else if (id.startsWith("row.")) {
                SlotSnapshot row = bag.get(Integer.parseInt(id.substring(4)));
                if (whole || pickingInputs) {
                    if (!chosen.add(row)) chosen.remove(row);
                } else select(row.itemKey().get());
            } else if ("preview".equals(id)) {
                review = orders.preview(whole ? null : product, count, permitted());
            }
            if (review == null && !whole && product != null && !"confirm".equals(id)) {
                inspection = null;
                inspection = orders.inspect(product, count, permitted(), stock);
            }
        } catch (IllegalArgumentException | IllegalStateException | ArithmeticException failure) {
            review = null;
            orders.discard();
            message = failure instanceof ArithmeticException ? "数量过大，请减少新增量" : "未执行 · " + failure.getMessage();
            rejected.accept("TERMINAL_REQUEST_REFUSED");
        }
        publish();
    }

    private void select(ItemKey item) {
        product = item;
        pickingInputs = false;
        chosen.clear();
    }

    private List<UiForm.Row> rows() {
        List<UiForm.Row> rows = new ArrayList<>();
        if (warehouse) {
            for (int i = 0; i < keys.size(); i++) {
                ItemKey key = keys.get(i);
                rows.add(new UiForm.Row("stock." + i, key.toString(), "仓库估算",
                    Long.toString(stock.get(key)), key, key.equals(product)));
            }
        } else for (int i = 0; i < bag.size(); i++) {
            SlotSnapshot slot = bag.get(i);
            if (slot.presence() != SlotPresence.OCCUPIED || slot.slotIndex() >= 36) continue;
            ItemKey item = slot.itemKey().get();
            String location = (slot.slotIndex() < 9 ? "快捷栏" : "背包") + " · 第 " + (slot.slotIndex() + 1) + " 格";
            rows.add(new UiForm.Row("row." + i, item.toString(), location, Long.toString(slot.count()), item,
                whole || pickingInputs ? chosen.contains(slot) : item.equals(product)));
        }
        return rows;
    }

    private UiLayout diagram() {
        if (review != null) return review.diagram;
        if (whole) {
            List<UiCell> items = new ArrayList<>();
            items.add(UiCell.label("整堆用料"));
            for (SlotSnapshot row : chosen) items.add(UiCell.item(row.itemKey().get().toString(), row));
            int[] parent = new int[items.size()];
            parent[0] = -1;
            return UiLayout.tree(UiLayout.Direction.DOWN, items, parent);
        }
        List<UiCell> cells = new ArrayList<>();
        SlotSnapshot sample = product == null ? SlotSnapshot.empty(0) : SlotSnapshot.occupied(0, product, count);
        cells.add(UiCell.target(product == null ? "选择合成目标" : product.toString(), sample, "target"));
        if (inspection == null) return UiLayout.tree(UiLayout.Direction.DOWN, cells, -1);
        for (int i = 1; i < inspection.nodes.size(); i++) {
            SlotSnapshot node = inspection.nodes.get(i);
            cells.add(UiCell.item(node.itemKey().get().toString(), node));
        }
        return UiLayout.tree(UiLayout.Direction.DOWN, cells, inspection.parents.stream().mapToInt(i -> i).toArray());
    }

    private void publish() {
        version = version.next();
        Map<String, String> buttons = new LinkedHashMap<>();
        List<UiForm.Counter> fields = new ArrayList<>();
        List<String> lines = new ArrayList<>();
        Map<String, String> facts = new LinkedHashMap<>();
        Map<Integer, Long> gaps = Collections.emptyMap();
        long maximum = 0;
        int tools = 0;
        if (review != null) {
            lines.addAll(review.description);
            buttons.put("edit", "返回修改");
            buttons.put("confirm", "确认开工");
        } else {
            if (!whole && !pickingInputs) buttons.put("source", warehouse ? "背包" : "仓库");
            buttons.put("refresh", "刷新");
            tools = buttons.size();
            if (!message.isEmpty()) lines.add(message);
            buttons.put("mode", whole ? "按成品" : "按整堆");
            if (whole) {
                lines.add(chosen.isEmpty() ? "选择一批原料的完整堆叠。" : "已选 " + chosen.size() + " 格");
                if (!chosen.isEmpty()) buttons.put("preview", "预览");
            } else if (product == null) {
                lines.add("点选物品，或从两侧拖入成品。");
                lines.add("在「设备」中绑定单机。");
            } else {
                if (inspection != null) {
                    gaps = inspection.shortfalls;
                    maximum = inspection.maxFromKnownInputs;
                    if (!inspection.note.isEmpty()) lines.add(inspection.note);
                    if (inspection.batches > 0) {
                        facts.put("配方功率", inspection.power + " EU/t");
                        facts.put("基础耗时", inspection.ticks / 20 + (inspection.ticks % 20 == 0 ? "" :
                            String.format(java.util.Locale.ROOT, ".%02d", inspection.ticks % 20 * 5)) + " s");
                        facts.put("计划批次", Long.toString(inspection.batches));
                    }
                }
                lines.add(chosen.isEmpty() ? "按已知库存估算，开工前核对。" : "仅使用所选 " + chosen.size() + " 格与空格。");
                buttons.put("inputs", pickingInputs ? "选样品" : "选用料");
                buttons.put("preview", "预览");
                fields.add(new UiForm.Counter("count", "新增量", count, 1, Long.MAX_VALUE, 1));
            }
            if (product == null && !whole && message.isEmpty()) {
                String previous = status.get();
                if (!previous.isEmpty()) lines.add(previous);
            }
        }
        String caption = warehouse ? "仓库库存" : whole || pickingInputs ? "选择用料" : "背包物品";
        UiForm form = new UiForm(caption, warehouse ? "暂无库存" : "暂无物品",
            review != null ? "核对用料" : whole ? "单批加工" : "合成目标", rows(), fields, review != null);
        UiWorkspace board = new UiWorkspace("订单队列", "配方树", "缺料明细", "仅缺料", tools,
            fields.isEmpty() ? null : "quantity", maximum, gaps, facts);
        model = new UiPanelModel(version, lines, buttons, diagram(), form, board);
    }
}
