package com.gtnhflow.platform.perception.adapter;

import java.util.Map;

import com.google.common.collect.MapMaker;

/** Main-thread identity serials for replaceable parts. Weak keys do not retain unloaded hosts. */
final class ComponentIdentities {

    private final Map<Object, Integer> serials = new MapMaker().weakKeys().makeMap();
    private int nextSerial;

    long token(int modelOrSide, Object component) {
        int serial = component == null ? 0 : serials.computeIfAbsent(component, ignored -> ++nextSerial);
        return ((long) modelOrSide << 32) | (serial & 0xffffffffL);
    }
}
