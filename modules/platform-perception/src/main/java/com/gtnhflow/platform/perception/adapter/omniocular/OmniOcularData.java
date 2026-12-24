package com.gtnhflow.platform.perception.adapter.omniocular;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.gtnhflow.api.publicapi.model.EvidenceValue;

/** Bounded, display-only projection. A preview is never inventory, a slot number or a movement receipt. */
public final class OmniOcularData {

    private static final int LIMIT = 64;
    private static final String PREFIX = "preview.";

    private OmniOcularData() {}

    public static void project(Map<String, String> fields, Map<String, EvidenceValue<String>> attributes, boolean multi) {
        Projection view = new Projection(fields);
        view.items(multi);
        view.fluids(multi);
        int index = 0;
        for (Entry entry : view.entries.values()) {
            String key = PREFIX + index++ + ".";
            attributes.put(key + "type", EvidenceValue.known(entry.type));
            attributes.put(key + "id", EvidenceValue.known(entry.id));
            attributes.put(key + "meta", EvidenceValue.known(Integer.toString(entry.meta)));
            attributes.put(key + "count", EvidenceValue.known(Long.toString(entry.count)));
            attributes.put(key + "tagged", EvidenceValue.known(Boolean.toString(entry.tagged)));
        }
        if (index > 0 || view.partial) {
            attributes.put(PREFIX + "size", EvidenceValue.known(Integer.toString(index)));
            attributes.put(PREFIX + "partial", EvidenceValue.known(Boolean.toString(view.partial)));
        }
    }

    public interface Names {
        String item(int id, int meta);
        String fluid(String name);
    }

    /** Only locally resolved names are rendered. Never render server JavaScript, custom names or display tags. */
    public static List<String> lines(Map<String, EvidenceValue<String>> attributes, Names names) {
        int size = number(known(attributes, PREFIX + "size"), 0);
        if (size < 0 || size > LIMIT * 2) return Collections.emptyList();
        List<String> lines = new ArrayList<>();
        boolean partial = "true".equals(known(attributes, PREFIX + "partial"));
        for (int i = 0; i < size; i++) {
            String key = PREFIX + i + ".";
            String id = known(attributes, key + "id");
            String type = known(attributes, key + "type");
            String amount = known(attributes, key + "count");
            boolean item = "item".equals(type);
            String name = item ? names.item(number(id, -1), number(known(attributes, key + "meta"), -1))
                : "fluid".equals(type) ? names.fluid(id) : null;
            if (name == null || name.trim().isEmpty()) {
                partial = true;
                continue;
            }
            String marker = "true".equals(known(attributes, key + "tagged")) ? " §7[含标签]" : "";
            lines.add("§6预计产出 §r" + name + (item ? " §e× " : " §b") + amount + (item ? "" : " mB") + marker + "§r");
        }
        if (partial) lines.add("§7预计产出信息不完整§r");
        return Collections.unmodifiableList(lines);
    }

    private static String known(Map<String, EvidenceValue<String>> fields, String name) {
        EvidenceValue<String> field = fields.get(name);
        return field != null && field.isKnown() ? field.value().get() : "";
    }

    private static int number(String raw, int missing) {
        if (raw == null || raw.isEmpty()) return missing;
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException invalid) {
            return missing;
        }
    }

    private static final class Entry {
        final String type;
        final String id;
        final int meta;
        final boolean tagged;
        long count;

        Entry(String type, String id, int meta, boolean tagged, int count) {
            this.type = type;
            this.id = id;
            this.meta = meta;
            this.tagged = tagged;
            this.count = count;
        }
    }

    private static final class Projection {
        final Map<String, String> data;
        final Map<String, Entry> entries = new LinkedHashMap<>();
        boolean partial;

        Projection(Map<String, String> data) {
            this.data = data;
        }

        int limit(String length) {
            if (!data.containsKey(length)) return LIMIT;
            int value = number(data.get(length), -1);
            if (value < 0 || value > LIMIT) partial = true;
            return Math.max(0, Math.min(value, LIMIT));
        }

        void items(boolean multi) {
            // GT5U sends a dense list on a controller and sparse backing slots on a single device.
            // An extended save can duplicate the entire list. Select exactly one source per kind.
            boolean nativeData = multi ? data.containsKey("outputItemLength") : hasAny("outputRecipeItems");
            String prefix = nativeData ? (multi ? "outputItemStack" : "outputRecipeItems") : "mOutputItem";
            int length = nativeData && !multi ? LIMIT : limit(nativeData ? "outputItemLength" : "mOutputItemsLength");
            for (int i = 0; i < length; i++) {
                String key = prefix + i;
                if (!data.containsKey(key + ".id") && !data.containsKey(key + ".Count") && !(multi && nativeData)) continue;
                int id = number(data.get(key + ".id"), -1);
                int meta = number(data.get(key + ".Damage"), -1);
                // Multi outputItemCount is an int. Vanilla stack Count wraps past 127.
                int count = number(data.get(multi && nativeData ? "outputItemCount" + i : key + ".Count"), -1);
                if (id <= 0 || id > 65535 || meta < 0 || meta >= 32767 || count <= 0) {
                    partial = true;
                    continue;
                }
                add("item", Integer.toString(id), meta, count, key);
            }
        }

        boolean hasAny(String prefix) {
            for (String key : data.keySet()) if (key.startsWith(prefix)) return true;
            return false;
        }

        void fluids(boolean multi) {
            boolean nativeData = multi ? data.containsKey("outputFluidLength") : hasAny("outputRecipeFluid.");
            int length = multi ? limit(nativeData ? "outputFluidLength" : "mOutputFluidsLength") : 1;
            for (int i = 0; i < length; i++) {
                String key = multi ? "mOutputFluids" + i : nativeData ? "outputRecipeFluid" : "mOutputFluid";
                String name = data.get(multi && nativeData ? "outputFluidName" + i : key + ".FluidName");
                String amount = data.get(multi && nativeData ? "outputFluidCount" + i : key + ".Amount");
                if (name == null && amount == null && !(multi && nativeData)) continue;
                int count = number(amount, -1);
                if (name == null || name.isEmpty() || name.length() > 128 || count <= 0) {
                    partial = true;
                    continue;
                }
                add("fluid", name, 0, count, key);
            }
        }

        void add(String kind, String id, int meta, int count, String key) {
            boolean tagged = data.containsKey(key + ".tagged");
            String identity = kind + ":" + meta + ":" + (tagged ? key + ":" : "-:") + id;
            Entry entry = entries.get(identity);
            if (entry == null) entries.put(identity, new Entry(kind, id, meta, tagged, count));
            else entry.count += count; // At most 64 positive int quantities.
        }
    }
}
