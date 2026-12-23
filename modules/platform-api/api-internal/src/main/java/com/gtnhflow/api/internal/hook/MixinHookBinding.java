package com.gtnhflow.api.internal.hook;

/**
 * Assembly-only binding point implemented by {@code platform-mixins} and wired exclusively by
 * {@code app-bootstrap}. When unbound, mixins preserve vanilla player behavior.
 */
public interface MixinHookBinding {

    void bindTelemetryHook(TelemetryPacketHook hook);

    void bindContainerHook(ContainerWindowHook hook);

    void unbindAll();
}
