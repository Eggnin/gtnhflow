package com.gtnhflow.bootstrap;

import java.util.function.LongSupplier;

import net.minecraft.client.gui.inventory.GuiContainer;

import org.lwjgl.input.Keyboard;

import com.gtnhflow.api.internal.hook.ContainerHookDecision;
import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.internal.hook.ContainerWindowHook;
import com.gtnhflow.api.internal.hook.MixinHookBinding;
import com.gtnhflow.api.internal.hook.WindowItemCounts;
import com.gtnhflow.api.internal.hook.WindowPresentation;
import com.gtnhflow.api.internal.permit.ControlLease;
import com.gtnhflow.api.internal.permit.LeaseRenewalStatus;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.service.ConfigScope;
import com.gtnhflow.api.publicapi.service.ConfigService;
import com.gtnhflow.api.publicapi.service.ConfigSnapshot;
import com.gtnhflow.platform.diagnostics.BlackBoxDiagnosticsSink;
import com.gtnhflow.platform.diagnostics.DiagnosticsClock;
import com.gtnhflow.platform.mixins.PlatformMixinHookBinding;
import com.gtnhflow.platform.motor.MotorClock;
import com.gtnhflow.platform.motor.MotorPlayerController;
import com.gtnhflow.platform.motor.PlatformMotorService;
import com.gtnhflow.platform.motor.adapter.Ae2TerminalProtocolAdapter;
import com.gtnhflow.platform.motor.adapter.DirectBlockStorageAdapter;
import com.gtnhflow.platform.motor.container.ProtocolAdapter;
import com.gtnhflow.platform.perception.PerceptionClock;
import com.gtnhflow.platform.perception.PerceptionConfig;
import com.gtnhflow.platform.perception.WorldPerceptionService;
import com.gtnhflow.platform.perception.WorldProbeAccess;
import com.gtnhflow.platform.runtime.PlatformRuntime;
import com.gtnhflow.platform.runtime.RuntimeClock;
import com.gtnhflow.platform.runtime.RuntimeConfig;
import com.gtnhflow.platform.ui.PlayerCommands;
import com.gtnhflow.platform.ui.UiHost;

/** One client process, with fresh world-scoped bindings on each join or player change. */
final class ClientPlatform {

    final UiHost ui;
    final PlatformRuntime runtime;
    final WorldPerceptionService perception;
    final WorldPerception diagnosticPerception;
    final PlatformMotorService motor;
    final ClientDiagnostics capture;
    private final MixinHookBinding hooks;
    private final Clock clock;
    private boolean escapeDown;

    ClientPlatform(Clock clock, WorldProbeAccess world, MotorPlayerController player,
        BlackBoxDiagnosticsSink diagnostics) {
        this(clock, world, player, diagnostics, null);
    }

    ClientPlatform(Clock clock, WorldProbeAccess world, MotorPlayerController player,
        BlackBoxDiagnosticsSink diagnostics, WindowPresentation<GuiContainer> windows) {
        this.clock = clock;
        capture = new ClientDiagnostics(diagnostics, clock);
        // Network hook failures go straight to the asynchronous event sink, never to live player suppliers.
        hooks = new PlatformMixinHookBinding(diagnostics::record, windows);
        perception = new WorldPerceptionService(PerceptionConfig.defaults(), clock, world, new PolicySource(), capture);
        // These callbacks are invoked only after construction. Only the kernel can issue permits.
        java.util.List<ProtocolAdapter> protocols = new java.util.ArrayList<>();
        if (player.windowTransport()
            .isPresent()) protocols.add(new Ae2TerminalProtocolAdapter(true));
        player.blockTransfers()
            .ifPresent(transport -> {
                transport.bind(perception::sampleDirectStorage, perception::storagePort, perception::selectedCarrier);
                protocols.add(new DirectBlockStorageAdapter(DirectBlockStorageAdapter.ADAPTER_STORAGE_DRAWERS, true));
                protocols.add(new DirectBlockStorageAdapter(DirectBlockStorageAdapter.ADAPTER_AIMED_DRAWER, true));
                protocols.add(new DirectBlockStorageAdapter(DirectBlockStorageAdapter.ADAPTER_JABBA_BARREL, true));
                protocols.add(new DirectBlockStorageAdapter(DirectBlockStorageAdapter.ADAPTER_TANK, true));
            });
        motor = new PlatformMotorService(clock, player, capture, this::renewLease, protocols);
        motor.bindWindowPublisher(perception::ingestVerifiedWindow);
        ui = new UiHost(diagnostics, clock::clientTick, clock::monotonicNanos);
        runtime = new PlatformRuntime(
            clock,
            RuntimeConfig.defaults(),
            perception,
            motor,
            perception,
            capture,
            ui.registry(),
            ui.kit(),
            null);
        diagnosticPerception = runtime.readOnlyPerception();
        capture.bind(diagnosticPerception, player, motor::activeContainerSession);
        perception.bindStorageViews(
            runtime.storageViews()::contains,
            runtime.storageViews()::change,
            runtime.storageViews()::hasPosition);
        perception.bindWithdrawalAccess(runtime.storageViews()::withdrawalAllowed);
        runtime.sessionManager()
            .addListener(motor);
        // The probe port already receives world starts. The listener also handles a final disconnect.
        runtime.sessionManager()
            .addListener(perception);
        ui.bind(runtime.i18nService(), runtime.taskKernel()::isEmergencyStopped);
        ui.bindPosition(diagnosticPerception::playerPosition);
    }

    void join(WorldKey profile, DimensionId dimension, String reason) {
        escapeDown = false;
        capture.detachWorld();
        hooks.unbindAll();
        runtime.sessionManager()
            .transitionSession(profile, dimension, reason);
        perception.reloadSpatialPolicyFromConfig(profile);
        hooks.bindTelemetryHook(perception);
        hooks.bindContainerHook(new WindowEvents());
        ui.sessionChanged(perception.currentSessionId(), dimension);
    }

    void leave(String reason) {
        escapeDown = false;
        capture.detachWorld();
        hooks.unbindAll();
        runtime.sessionManager()
            .endSession(reason);
        ui.sessionChanged(null, null);
    }

    void tick() {
        tick(true);
    }

    void tick(boolean allowDispatch) {
        clock.tick++;
        if (!allowDispatch) motor.yieldForPlayerInput();
        runtime.onClientTick(allowDispatch);
        invalidateUnboundWindow();
        capture.tick();
    }

    void cameraMotion(int dx, int dy) {
        if (dx != 0 || dy != 0) motor.yieldForPlayerInput();
    }

    private void invalidateUnboundWindow() {
        if (!motor.activeContainerSession()
            .isPresent()) {
            perception.notifyWindowInvalidated();
        }
    }

    void emergencyStop() {
        if (!runtime.taskKernel()
            .isEmergencyStopped()) {
            runtime.taskKernel()
                .triggerEmergencyStop("EMERGENCY_STOPPED");
            perception.notifyWindowInvalidated();
        }
    }

    /** Polling and key events may both see the same press, including when vanilla opens its menu. */
    boolean observeKey(int key, boolean down) {
        if (key != Keyboard.KEY_ESCAPE) return false;
        boolean pressed = down && !escapeDown;
        escapeDown = down;
        if (pressed) pauseAll();
        return pressed;
    }

    void pauseAll() {
        runtime.runtimeTaskKernel()
            .pauseAllByPlayer();
        invalidateUnboundWindow();
    }

    PlayerCommands controls(java.io.File logs) {
        return new PlayerCommands(
            runtime.taskKernel(),
            this::pauseAll,
            () -> observeKey(Keyboard.KEY_ESCAPE, true),
            runtime.storageViews()::grantedTargets,
            runtime.storageViews()::windowAllowed,
            runtime.storageViews()::withdrawalAllowed,
            target -> runtime.storageViews()
                .change(target, false),
            logs);
    }

    private LeaseRenewalStatus renewLease(ControlLease lease, long now) {
        return runtime.permitIssuer()
            .renewLease(lease, now);
    }

    private final class WindowEvents implements ContainerWindowHook {

        @Override
        public void onWindowInitialized(int id, int type, int slots, long now) {
            motor.onWindowInitialized(id, type, slots, now);
        }

        @Override
        public void onBlockStateApplied(BlockPos3 pos, int block, int meta, long now) {
            motor.onBlockStateApplied(pos, block, meta, now);
        }

        @Override
        public void onBlockActionApplied(BlockPos3 pos, int block, int action, int value, long now) {
            motor.onBlockActionApplied(pos, block, action, value, now);
        }

        @Override
        public void onNativeHandApplied(long now) {
            motor.onNativeHandApplied(now);
            invalidateUnboundWindow();
        }

        @Override
        public void onInventorySlotApplied(int id, int slot, long now) {
            motor.onInventorySlotApplied(id, slot, now);
        }

        @Override
        public void onWindowContentsApplied(int id, int count, long now) {
            motor.onWindowContentsApplied(id, count, now);
            invalidateUnboundWindow();
        }

        @Override
        public void onCursorApplied(boolean empty, long now) {
            motor.onCursorApplied(empty, now);
            invalidateUnboundWindow();
        }

        @Override
        public void onBlockUseObserved(BlockPos3 position, int face, long now) {
            motor.onBlockUseObserved(position, face, now);
        }

        @Override
        public void onItemUseObserved(long now) {
            motor.onItemUseObserved(now);
        }

        @Override
        public void onWindowIdObserved(int windowId, int windowType, int containerSlots, long now) {
            motor.onWindowIdObserved(windowId, windowType, containerSlots, now);
        }

        @Override
        public void onWindowItemsObserved(int windowId, WindowItemCounts counts, long now) {
            motor.onWindowItemsObserved(windowId, counts, now);
        }

        @Override
        public void onSlotUpdateObserved(int windowId, int slotIndex, int count, long now) {
            motor.onSlotUpdateObserved(windowId, slotIndex, count, now);
        }

        @Override
        public void onWindowClickObserved(int windowId, int slotIndex, int button, int mode, short actionNumber,
            long now) {
            motor.onWindowClickObserved(windowId, slotIndex, button, mode, actionNumber, now);
        }

        @Override
        public ContainerHookDecision onWindowOpen(ContainerWindowEvent event) {
            perception.notifyWindowInvalidated();
            return motor.onWindowOpen(event);
        }

        @Override
        public void onWindowClosed(int windowId, long now) {
            perception.notifyWindowInvalidated();
            motor.onWindowClosed(windowId, now);
        }

        @Override
        public void onTransactionConfirmed(int windowId, short actionNumber, boolean accepted, long now) {
            try {
                motor.onTransactionConfirmed(windowId, actionNumber, accepted, now);
            } finally {
                // Receipt validation itself can expire the attempt and release the window before the next tick.
                invalidateUnboundWindow();
            }
        }
    }

    /** The runtime creates the authoritative config service after the probe port is constructed. */
    private final class PolicySource implements ConfigService {

        @Override
        public ConfigSnapshot read(ConfigScope scope, WorldKey profile, String namespace) {
            return runtime.configService()
                .read(scope, profile, namespace);
        }

        @Override
        public int currentFormatVersion(String namespace) {
            return runtime.configService()
                .currentFormatVersion(namespace);
        }

        @Override
        public void write(ConfigSnapshot snapshot) {
            throw new UnsupportedOperationException("Spatial policy access is read-only");
        }
    }

    static final class Clock implements RuntimeClock, PerceptionClock, MotorClock, DiagnosticsClock {

        private final LongSupplier nanos;
        private long tick;

        Clock() {
            this(System::nanoTime);
        }

        Clock(LongSupplier nanos) {
            this.nanos = nanos;
        }

        @Override
        public long clientTick() {
            return tick;
        }

        @Override
        public long monotonicNanos() {
            return nanos.getAsLong();
        }

        @Override
        public long epochMillis() {
            return System.currentTimeMillis();
        }
    }
}
