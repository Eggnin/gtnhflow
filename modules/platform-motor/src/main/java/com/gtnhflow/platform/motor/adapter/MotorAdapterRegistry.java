package com.gtnhflow.platform.motor.adapter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.gtnhflow.platform.motor.container.ProtocolAdapter;

/**
 * Instance-scoped factory/registry for optional MC 1.7.10 protocol adapters (zero static mutable
 * state or static collections, B01 compliant).
 */
public final class MotorAdapterRegistry {

    private final List<ProtocolAdapter> adapters;

    public MotorAdapterRegistry(List<ProtocolAdapter> adapters) {
        List<ProtocolAdapter> copy = new ArrayList<ProtocolAdapter>();
        if (adapters != null) {
            for (ProtocolAdapter adapter : adapters) {
                if (adapter != null) {
                    copy.add(adapter);
                }
            }
        }
        this.adapters = Collections.unmodifiableList(copy);
    }

    public static MotorAdapterRegistry createDefault() {
        List<ProtocolAdapter> list = new ArrayList<ProtocolAdapter>(7);
        list.add(new Ae2TerminalProtocolAdapter());
        list.add(new ModularUiProtocolAdapter());
        list.add(new NeiOverlayProtocolAdapter());
        list.add(new DirectBlockStorageAdapter(DirectBlockStorageAdapter.ADAPTER_STORAGE_DRAWERS));
        list.add(new DirectBlockStorageAdapter(DirectBlockStorageAdapter.ADAPTER_JABBA_BARREL));
        list.add(new DirectBlockStorageAdapter(DirectBlockStorageAdapter.ADAPTER_GT_CHEST));
        list.add(new DirectBlockStorageAdapter(DirectBlockStorageAdapter.ADAPTER_GT_TANK));
        return new MotorAdapterRegistry(list);
    }

    public List<ProtocolAdapter> adapters() {
        return adapters;
    }
}
