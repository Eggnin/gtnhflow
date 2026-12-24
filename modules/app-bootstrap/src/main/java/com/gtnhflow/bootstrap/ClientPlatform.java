package com.gtnhflow.bootstrap;

import java.io.File;
import java.util.Collections;
import java.util.function.LongSupplier;

import com.gtnhflow.api.internal.hook.ContainerHookDecision;
import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.internal.hook.ContainerWindowHook;
import com.gtnhflow.api.internal.hook.MixinHookBinding;
import com.gtnhflow.api.internal.hook.WindowItemCounts;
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
import com.gtnhflow.platform.perception.PerceptionClock;
import com.gtnhflow.platform.perception.PerceptionConfig;
import com.gtnhflow.platform.perception.WorldPerceptionService;
import com.gtnhflow.platform.perception.WorldProbeAccess;
import com.gtnhflow.platform.runtime.PlatformRuntime;
import com.gtnhflow.platform.runtime.RuntimeClock;
import com.gtnhflow.platform.runtime.RuntimeConfig;
import com.gtnhflow.platform.ui.ConsoleClient;
import com.gtnhflow.platform.ui.FlowConsole;

/** One client process, with fresh world-scoped bindings on each join or player change. */
final class ClientPlatform {

    final FlowConsole console;
    final ConsoleClient consoleClient;
    final ClientShortcuts shortcuts;
    final PlatformRuntime runtime;
    final WorldPerceptionService perception;
    final WorldPerception consolePerception;
    final PlatformMotorService motor;
    final ClientDiagnostics capture;
    private final MixinHookBinding hooks;
    private final Clock clock;

    ClientPlatform(Clock clock, WorldProbeAccess world, MotorPlayerController player,
        BlackBoxDiagnosticsSink diagnostics) {
        this(clock, world, player, diagnostics, null);
    }

    ClientPlatform(Clock clock, WorldProbeAccess world, MotorPlayerController player,
        BlackBoxDiagnosticsSink diagnostics, File gameDirectory) {
        this.clock = clock;
        capture = new ClientDiagnostics(diagnostics, clock);
        // Network hook failures go straight to the asynchronous event sink, never to live player suppliers.
        hooks = new PlatformMixinHookBinding(diagnostics::record);
        perception = new WorldPerceptionService(PerceptionConfig.defaults(), clock, world, new PolicySource(), capture);
        // These callbacks are invoked only after construction. Only the kernel can issue permits.
        // No extra protocol adapter is enabled without its own verified receipt path.
        motor = new PlatformMotorService(clock, player, capture, this::renewLease, Collections.emptyList());
        console = new FlowConsole(diagnostics);
        runtime = new PlatformRuntime(
            clock,
            RuntimeConfig.defaults(),
            perception,
            motor,
            perception,
            capture,
            console.registry(),
            console.kit(),
            null);
        consolePerception = runtime.readOnlyPerception();
        capture.bind(consolePerception, player, motor::activeContainerSession);
        perception.bindStorageViews(
            runtime.storageViews()::contains,
            runtime.storageViews()::change,
            runtime.storageViews()::hasPosition);
        runtime.sessionManager()
            .addListener(motor);
        // The probe port already receives world starts. The listener also handles a final disconnect.
        runtime.sessionManager()
            .addListener(perception);
        shortcuts = new ClientShortcuts(runtime.shortcutRegistry());
        consoleClient = new ConsoleClient(
            console,
            shortcuts::emergencyKey,
            shortcuts::panelKey,
            shortcuts::restrictionsKey);
        console.bind(
            runtime.taskKernel(),
            consolePerception,
            runtime.i18nService(),
            clock::clientTick,
            clock::monotonicNanos,
            () -> {
                if (gameDirectory == null) {
                    console.postFeedback("未设置游戏目录");
                    return;
                }
                ConsoleClient.openLogDirectory(
                    new File(gameDirectory, "logs/gtnhflow"),
                    diagnostics.activeLogDirectoryPath(),
                    console.feedbackReceiver());
            });
    }

    void join(WorldKey profile, DimensionId dimension, String reason) {
        capture.detachWorld();
        hooks.unbindAll();
        runtime.sessionManager()
            .transitionSession(profile, dimension, reason);
        perception.reloadSpatialPolicyFromConfig(profile);
        hooks.bindTelemetryHook(perception);
        hooks.bindContainerHook(new WindowEvents());
        consoleClient.sessionChanged();
    }

    void leave(String reason) {
        capture.detachWorld();
        hooks.unbindAll();
        runtime.sessionManager()
            .endSession(reason);
        consoleClient.sessionChanged();
    }

    void tick() {
        tick(true);
    }

    void tick(boolean allowDispatch) {
        clock.tick++;
        runtime.onClientTick(allowDispatch);
        invalidateUnboundWindow();
        capture.tick();
        console.tick();
    }

    boolean hasInFlightControl() {
        // Pending atomic actions keep their resource group until a receipt or revocation.
        return runtime.runtimePermitIssuer()
            .activeLeaseCount() > 0
            || runtime.resourceLockManager()
                .activeLockCount() > 0
            || motor.activeContainerSession()
                .isPresent();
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

    void manualInput(boolean held) {
        if (!held) {
            // Only the separate, explicit player confirmation path may reset an emergency stop.
            runtime.runtimeTaskKernel()
                .clearPlayerTakeover();
        } else if (!runtime.runtimeTaskKernel()
            .isPlayerTakeoverActive()) {
                runtime.runtimeTaskKernel()
                    .triggerPlayerTakeover("PLAYER_TAKEOVER");
                perception.notifyWindowInvalidated();
            }
    }

    private LeaseRenewalStatus renewLease(ControlLease lease, long now) {
        return runtime.permitIssuer()
            .renewLease(lease, now);
    }

    private final class WindowEvents implements ContainerWindowHook {

        @Override
        public void onBlockUseObserved(BlockPos3 position, int face, long now) {
            motor.onBlockUseObserved(position, face, now);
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
