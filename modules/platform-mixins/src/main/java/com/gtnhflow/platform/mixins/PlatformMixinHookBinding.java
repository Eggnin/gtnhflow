package com.gtnhflow.platform.mixins;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.logging.Logger;

import net.minecraft.client.gui.inventory.GuiContainer;

import com.gtnhflow.api.internal.hook.ContainerWindowHook;
import com.gtnhflow.api.internal.hook.MixinHookBinding;
import com.gtnhflow.api.internal.hook.TelemetryPacketHook;
import com.gtnhflow.api.internal.hook.WindowPresentation;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;

/**
 * Host binder implementing {@link MixinHookBinding} for explicit assembly wiring by
 * {@code app-bootstrap}. Exposes no static locator or hook getters; binding and unbinding are
 * performed exclusively through this injected instance (ARCHITECTURE_RULES.md §2.1 & §2.4).
 */
public final class PlatformMixinHookBinding implements MixinHookBinding {

    private final HookBindingSlot slot;
    private final Consumer<DiagnosticsEvent> reporter;
    private final WindowPresentation<GuiContainer> screens;

    /** Bind windows on the client thread. The reporter may only enqueue immutable events on either thread. */
    public PlatformMixinHookBinding(Consumer<DiagnosticsEvent> reporter) {
        this(MixinHookGateway.activeSlot(), reporter, null);
    }

    public PlatformMixinHookBinding(Consumer<DiagnosticsEvent> reporter, WindowPresentation<GuiContainer> screens) {
        this(MixinHookGateway.activeSlot(), reporter, screens);
    }

    PlatformMixinHookBinding(HookBindingSlot slot, Consumer<DiagnosticsEvent> reporter) {
        this(slot, reporter, null);
    }

    PlatformMixinHookBinding(HookBindingSlot slot, Consumer<DiagnosticsEvent> reporter, WindowPresentation<GuiContainer> screens) {
        this.slot = Objects.requireNonNull(slot, "slot");
        this.reporter = Objects.requireNonNull(reporter, "reporter");
        this.screens = screens;
    }

    static void warn(String message) {
        try {
            Logger.getLogger("GTNHFlow").warning(message);
        } catch (RuntimeException | LinkageError loggingFailed) {
            // A failing logging handler must not prevent the original packet or GUI operation.
            System.err.println("[GTNHFlow] " + message);
        }
    }

    @Override
    public void bindTelemetryHook(TelemetryPacketHook hook) {
        this.slot.bindTelemetryHook(hook, reporter);
    }

    @Override
    public void bindContainerHook(ContainerWindowHook hook) {
        this.slot.bindContainerHook(hook, reporter, screens);
    }

    @Override
    public void unbindAll() {
        this.slot.unbindAll();
    }
}
