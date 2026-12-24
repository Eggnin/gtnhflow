package com.gtnhflow.platform.mixins;

import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

import net.minecraft.client.gui.inventory.GuiContainer;

import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.internal.hook.ContainerHookDecision;
import com.gtnhflow.api.internal.hook.WindowPresentation;
import com.gtnhflow.api.internal.hook.ContainerWindowHook;
import com.gtnhflow.api.internal.hook.TelemetryHookDecision;
import com.gtnhflow.api.internal.hook.TelemetryPacketHook;
import com.gtnhflow.api.internal.hook.TelemetryPacketPayload;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;

/** Publish each hook and its error reporter together. An old binding cannot suppress a new session's HUD. */
final class HookBindingSlot {

    private volatile BoundHook<TelemetryPacketHook> telemetry;
    private volatile BoundWindow container;

    void bindTelemetryHook(TelemetryPacketHook hook, Consumer<DiagnosticsEvent> reporter) {
        telemetry = hook == null ? null : new BoundHook<>(hook, reporter);
    }

    void bindContainerHook(ContainerWindowHook hook, Consumer<DiagnosticsEvent> reporter,
        WindowPresentation<GuiContainer> screens) {
        container = hook == null ? null : new BoundWindow(hook, reporter, screens);
    }

    void unbindAll() {
        telemetry = null;
        container = null;
    }

    boolean hasContainerHook() {
        return clientHook() != null;
    }

    // Check before a merged method reads any player, GUI or container field.
    private BoundWindow clientHook() {
        BoundWindow bound = container;
        if (bound != null && bound.bindingThread != Thread.currentThread()) {
            bound.report("MIXIN_WRONG_THREAD", "非客户端主线程，忽略窗口通知");
            return null;
        }
        return bound;
    }

    TelemetryHookDecision dispatchTelemetryPacket(Supplier<TelemetryPacketPayload> copyPacket) {
        BoundHook<TelemetryPacketHook> bound = telemetry;
        if (bound == null) {
            return TelemetryHookDecision.PASS_THROUGH;
        }
        try {
            TelemetryPacketPayload payload = copyPacket.get();
            if (payload != null && bound == telemetry) {
                TelemetryHookDecision decision = bound.hook.onTelemetryPacketReceived(payload);
                if (bound == telemetry && decision != null) {
                    return decision;
                }
            }
        } catch (RuntimeException | LinkageError ex) {
            bound.failure("MIXIN_TELEMETRY_FAILED", ex);
        }
        return TelemetryHookDecision.PASS_THROUGH;
    }

    // Both extraction and delivery run synchronously on the binding thread, inside the failure boundary.
    void dispatchObservation(Supplier<Consumer<ContainerWindowHook>> extract) {
        BoundHook<ContainerWindowHook> bound = clientHook();
        if (bound == null) {
            return;
        }
        try {
            Consumer<ContainerWindowHook> observation = extract.get();
            if (observation != null && bound == container) {
                observation.accept(bound.hook);
            }
        } catch (RuntimeException | LinkageError ex) {
            bound.failure("MIXIN_WINDOW_OBSERVATION_FAILED", ex);
        }
    }

    void dispatchScreenChange(int closingId, ContainerWindowEvent opening, long now) {
        dispatchScreenChange(closingId, opening, now, null);
    }

    boolean dispatchScreenChange(int closingId, ContainerWindowEvent opening, long now, GuiContainer candidate) {
        BoundWindow bound = clientHook();
        if (bound == null) return false;
        if (closingId > 0) {
            try {
                bound.hook.onWindowClosed(closingId, now);
            } catch (RuntimeException | LinkageError ex) {
                bound.failure("MIXIN_WINDOW_CLOSE_FAILED", ex);
            }
        }
        if (opening != null && bound == container) {
            try {
                ContainerHookDecision decision = bound.hook.onWindowOpen(opening);
                return decision == ContainerHookDecision.HOLD_FOR_SYNC && closingId == 0 && candidate != null
                    && bound == container && bound.screens != null && bound.screens.hold(candidate) && bound == container;
            } catch (RuntimeException | LinkageError ex) {
                bound.failure("MIXIN_WINDOW_OPEN_FAILED", ex);
            }
        }
        return false;
    }

    GuiContainer inventoryReceiver() {
        BoundWindow bound = clientHook();
        if (bound == null || bound.screens == null) return null;
        try {
            GuiContainer receiver = bound.screens.inventoryReceiver();
            return bound == container ? receiver : null;
        } catch (RuntimeException | LinkageError ex) {
            bound.failure("MIXIN_WINDOW_INVENTORY_FAILED", ex);
            return null;
        }
    }

    void dispatchTransactionConfirmed(
        int windowId,
        short actionNumber,
        boolean accepted,
        long receivedAtMonotonicNanos) {
        BoundHook<ContainerWindowHook> bound = clientHook();
        if (bound != null) {
            try {
                bound.hook.onTransactionConfirmed(windowId, actionNumber, accepted, receivedAtMonotonicNanos);
            } catch (RuntimeException | LinkageError ex) {
                bound.failure("MIXIN_TRANSACTION_FAILED", ex);
            }
        }
    }

    private static final class BoundWindow extends BoundHook<ContainerWindowHook> {
        final WindowPresentation<GuiContainer> screens;

        BoundWindow(ContainerWindowHook hook, Consumer<DiagnosticsEvent> reporter, WindowPresentation<GuiContainer> screens) {
            super(hook, reporter);
            this.screens = screens;
        }
    }

    private static class BoundHook<T> {

        final Thread bindingThread = Thread.currentThread();
        final T hook;
        private final Consumer<DiagnosticsEvent> reporter;

        BoundHook(T hook, Consumer<DiagnosticsEvent> reporter) {
            this.hook = hook;
            this.reporter = reporter;
        }

        void failure(String reason, Throwable ex) {
            // Never include a packet, arbitrary exception text or a player-supplied string.
            report(reason, "钩子异常，保留原行为 (" + ex.getClass().getName() + ")");
        }

        void report(String reason, String message) {
            try {
                reporter.accept(DiagnosticsEvent.builder(
                    UUID.randomUUID().toString(), "platform-mixins", DiagCategory.UNCAUGHT_ERROR, DiagSeverity.ERROR)
                    .epochMillis(System.currentTimeMillis())
                    .monotonicNanos(System.nanoTime())
                    .reasonCode(reason)
                    .message(message)
                    .build());
            } catch (RuntimeException | LinkageError unavailable) {
                PlatformMixinHookBinding.warn(reason + " " + message);
            }
        }
    }
}
