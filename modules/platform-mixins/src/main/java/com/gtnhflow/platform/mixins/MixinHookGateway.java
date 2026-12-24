package com.gtnhflow.platform.mixins;

/** The merged client methods must check thread and binding before reading even one GUI or player field. */
public final class MixinHookGateway {

    private static final HookBindingSlot ACTIVE_SLOT = new HookBindingSlot();

    private MixinHookGateway() {}

    static HookBindingSlot activeSlot() {
        return ACTIVE_SLOT;
    }

    public static boolean hasContainerHook() {
        return ACTIVE_SLOT.hasContainerHook();
    }
}
