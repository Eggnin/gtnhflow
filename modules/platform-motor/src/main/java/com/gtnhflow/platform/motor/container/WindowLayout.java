package com.gtnhflow.platform.motor.container;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.publicapi.model.BlockPos3;

/** Structural facts only, with no items, ownership, click rights or mutable game objects. */
public final class WindowLayout {

    public interface Source {
        boolean recognizes(String containerType);
        Optional<WindowLayout> inspect(int windowId, int count);
        boolean stillCurrent(WindowLayout layout);
    }

    private final BlockPos3 position;
    private final int count;
    private final Map<Integer, Integer> inputs;
    private final Map<Integer, Integer> outputs;
    private final Map<Integer, Integer> backpack;
    private final Map<Integer, Integer> backing;

    /** Maps are backing index to window number. Unmapped auxiliary slots are never candidates. */
    public WindowLayout(BlockPos3 position, int count, Map<Integer, Integer> inputs,
        Map<Integer, Integer> outputs, Map<Integer, Integer> backpack) {
        this.position = Objects.requireNonNull(position);
        if (count <= 36 || count > Short.MAX_VALUE || inputs.isEmpty() || outputs.isEmpty() || backpack.size() != 36) {
            throw new IllegalArgumentException("缺少完整的窗口槽位布局");
        }
        this.count = count;
        Set<Integer> used = new HashSet<>();
        this.inputs = copy(inputs, count, used);
        this.outputs = copy(outputs, count, used);
        this.backpack = copy(backpack, count, used);
        if (!Collections.disjoint(inputs.keySet(), outputs.keySet()) || Collections.max(backpack.keySet()) >= 36) {
            throw new IllegalArgumentException("内部槽位重复或背包索引越界");
        }
        Map<Integer, Integer> all = new LinkedHashMap<>(inputs);
        all.putAll(outputs);
        backing = Collections.unmodifiableMap(all);
    }

    private static Map<Integer, Integer> copy(Map<Integer, Integer> mapping, int count, Set<Integer> used) {
        mapping.forEach((index, slot) -> {
            if (index < 0 || slot < 0 || slot >= count || !used.add(slot)) {
                throw new IllegalArgumentException("窗口槽号越界或重复");
            }
        });
        return Collections.unmodifiableMap(new LinkedHashMap<>(mapping));
    }

    public BlockPos3 position() { return position; }
    public int count() { return count; }
    public Map<Integer, Integer> inputs() { return inputs; }
    public Map<Integer, Integer> outputs() { return outputs; }
    public Map<Integer, Integer> backpack() { return backpack; }
    public Map<Integer, Integer> backing() { return backing; }

    public String role(int slot) {
        if (inputs.containsValue(slot)) return "INPUT";
        if (outputs.containsValue(slot)) return "OUTPUT";
        if (backpack.containsValue(slot)) return "PLAYER";
        return "OTHER";
    }
}
