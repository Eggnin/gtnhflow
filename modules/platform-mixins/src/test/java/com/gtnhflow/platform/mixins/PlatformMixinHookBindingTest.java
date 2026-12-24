package com.gtnhflow.platform.mixins;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.gtnhflow.api.internal.hook.ContainerHookDecision;
import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.internal.hook.ContainerWindowHook;
import com.gtnhflow.api.internal.hook.MixinHookBinding;
import com.gtnhflow.api.internal.hook.TelemetryHookDecision;
import com.gtnhflow.api.internal.hook.TelemetryPacketHook;
import com.gtnhflow.api.internal.hook.TelemetryPacketPayload;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;

final class PlatformMixinHookBindingTest {

    private final HookBindingSlot slot = MixinHookGateway.activeSlot();
    private final List<DiagnosticsEvent> errors = new ArrayList<>();
    private final PlatformMixinHookBinding binding = new PlatformMixinHookBinding(errors::add);
    private final TelemetryPacketPayload sample = new TelemetryPacketPayload(1, 2, 3, "tile", null, 10L);
    private final ContainerWindowEvent opening = new ContainerWindowEvent(2, "Container", null, 20L);

    @AfterEach
    void tearDown() {
        binding.unbindAll();
    }

    @Test
    void unboundPartialAndFullUnbindDoNotReadPacketsOrDeliverStaleCallbacks() {
        Assertions.assertFalse(MixinHookGateway.hasContainerHook());
        Assertions.assertEquals(TelemetryHookDecision.PASS_THROUGH,
            slot.dispatchTelemetryPacket(() -> Assertions.fail("unbound extractor ran")));

        List<String> received = new ArrayList<>();
        binding.bindContainerHook(new WindowHook() {
            @Override
            public ContainerHookDecision onWindowOpen(ContainerWindowEvent event) {
                received.add("open");
                return null;
            }

            @Override
            public void onWindowClosed(int windowId, long now) {
                received.add("close");
            }

            @Override
            public void onTransactionConfirmed(int id, short number, boolean accepted, long now) {
                received.add("tx");
            }
        });
        binding.bindTelemetryHook(payload -> TelemetryHookDecision.SUPPRESS_HUD_UPDATE);
        Assertions.assertEquals(TelemetryHookDecision.SUPPRESS_HUD_UPDATE, slot.dispatchTelemetryPacket(() -> sample));
        binding.bindTelemetryHook(null);
        Assertions.assertEquals(TelemetryHookDecision.PASS_THROUGH, slot.dispatchTelemetryPacket(() -> sample));
        Assertions.assertTrue(MixinHookGateway.hasContainerHook());
        slot.dispatchScreenChange(1, opening, 20L);
        slot.dispatchTransactionConfirmed(2, (short) 1, true, 25L);
        binding.unbindAll();
        slot.dispatchScreenChange(2, opening, 30L);
        slot.dispatchTransactionConfirmed(2, (short) 1, true, 35L);
        Assertions.assertEquals(Arrays.asList("close", "open", "tx"), received);
        Assertions.assertTrue(errors.isEmpty());
    }

    @Test
    void telemetryRebindDuringCopyCannotDeliverOldPacketToEitherHook() {
        AtomicInteger calls = new AtomicInteger();
        TelemetryPacketHook hook = payload -> {
            calls.incrementAndGet();
            return TelemetryHookDecision.SUPPRESS_HUD_UPDATE;
        };
        binding.bindTelemetryHook(hook);
        TelemetryHookDecision decision = slot.dispatchTelemetryPacket(() -> {
            binding.bindTelemetryHook(hook);
            return sample;
        });
        Assertions.assertEquals(TelemetryHookDecision.PASS_THROUGH, decision);
        Assertions.assertEquals(0, calls.get());
    }

    @Test
    void reusingSameHookWhileNetworkCallbackIsRunningDiscardsOldDecision() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        TelemetryPacketHook hook = payload -> {
            entered.countDown();
            try {
                Assertions.assertTrue(release.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new AssertionError(ex);
            }
            return TelemetryHookDecision.SUPPRESS_HUD_UPDATE;
        };
        binding.bindTelemetryHook(hook);
        CompletableFuture<TelemetryHookDecision> netty =
            CompletableFuture.supplyAsync(() -> slot.dispatchTelemetryPacket(() -> sample));
        try {
            Assertions.assertTrue(entered.await(5, TimeUnit.SECONDS));
            binding.unbindAll();
            binding.bindTelemetryHook(hook);
        } finally {
            release.countDown();
        }
        Assertions.assertEquals(TelemetryHookDecision.PASS_THROUGH, netty.get(5, TimeUnit.SECONDS));
        Assertions.assertEquals(TelemetryHookDecision.SUPPRESS_HUD_UPDATE, slot.dispatchTelemetryPacket(() -> sample));
        Assertions.assertTrue(errors.isEmpty());
    }

    @Test
    void changingWindowBindingDuringCloseDoesNotReplayOpenIntoNewSession() {
        binding.bindContainerHook(new WindowHook() {
            @Override
            public void onWindowClosed(int windowId, long now) {
                binding.bindContainerHook(new WindowHook());
            }
        });
        slot.dispatchScreenChange(1, opening, 20L);
        Assertions.assertTrue(errors.isEmpty());
    }

    @Test
    void wrongThreadIsRejectedBeforeAnyWindowHook() throws Exception {
        binding.bindContainerHook(new WindowHook());
        CompletableFuture.runAsync(() -> {
            Assertions.assertFalse(MixinHookGateway.hasContainerHook());
            slot.dispatchScreenChange(1, opening, 20L);
            slot.dispatchTransactionConfirmed(1, (short) 2, true, 30L);
        }).get(5, TimeUnit.SECONDS);
        Assertions.assertEquals(3, errors.size());
        for (DiagnosticsEvent event : errors) {
            Assertions.assertEquals("MIXIN_WRONG_THREAD", event.reasonCode());
        }
        Assertions.assertTrue(MixinHookGateway.hasContainerHook());
    }

    @Test
    void hookFailuresAreReportedWithoutExceptionTextOrOriginalPackets() throws Exception {
        binding.bindTelemetryHook(payload -> {
            throw new NoSuchMethodError("private packet text");
        });
        Assertions.assertEquals(TelemetryHookDecision.PASS_THROUGH,
            CompletableFuture.supplyAsync(() -> slot.dispatchTelemetryPacket(() -> sample)).get(5, TimeUnit.SECONDS));
        binding.bindContainerHook(new WindowHook() {
            @Override
            public ContainerHookDecision onWindowOpen(ContainerWindowEvent event) {
                throw new IllegalStateException("private window text");
            }

            @Override
            public void onWindowClosed(int windowId, long now) {
                throw new IllegalArgumentException();
            }

            @Override
            public void onTransactionConfirmed(int id, short number, boolean accepted, long now) {
                throw new NoClassDefFoundError();
            }
        });
        slot.dispatchScreenChange(1, opening, 20L);
        slot.dispatchTransactionConfirmed(2, (short) 1, true, 30L);
        Assertions.assertEquals(Arrays.asList("MIXIN_TELEMETRY_FAILED", "MIXIN_WINDOW_CLOSE_FAILED",
            "MIXIN_WINDOW_OPEN_FAILED", "MIXIN_TRANSACTION_FAILED"),
            errors.stream().map(DiagnosticsEvent::reasonCode).collect(Collectors.toList()));
        for (DiagnosticsEvent error : errors) {
            Assertions.assertEquals(DiagCategory.UNCAUGHT_ERROR, error.category());
            Assertions.assertFalse(error.message().contains("private"));
            Assertions.assertTrue(error.details().isEmpty());
        }
    }

    @Test
    void brokenReporterCannotEscapeNetworkCallback() throws Exception {
        AtomicInteger reports = new AtomicInteger();
        new PlatformMixinHookBinding(event -> {
            reports.incrementAndGet();
            throw new IllegalStateException("unavailable");
        }).bindTelemetryHook(payload -> {
            throw new IllegalStateException();
        });
        Assertions.assertEquals(TelemetryHookDecision.PASS_THROUGH,
            CompletableFuture.supplyAsync(() -> slot.dispatchTelemetryPacket(() -> sample)).get(5, TimeUnit.SECONDS));
        Assertions.assertEquals(1, reports.get());
    }

    @Test
    void exposesNoPublicStaticServiceLocatorOrHookGetters() {
        for (Class<?> clazz : new Class<?>[] { PlatformMixinHookBinding.class, MixinHookGateway.class }) {
            for (Method method : clazz.getDeclaredMethods()) {
                if (Modifier.isPublic(method.getModifiers())) {
                    Class<?> ret = method.getReturnType();
                    Assertions.assertFalse(TelemetryPacketHook.class.isAssignableFrom(ret)
                        || ContainerWindowHook.class.isAssignableFrom(ret)
                        || MixinHookBinding.class.isAssignableFrom(ret)
                        || HookBindingSlot.class.isAssignableFrom(ret), method.toString());
                    if (clazz == MixinHookGateway.class) {
                        Assertions.assertFalse(method.getName().startsWith("bind")
                            || method.getName().startsWith("unbind"));
                    }
                }
            }
        }
    }

    private static class WindowHook implements ContainerWindowHook {
        @Override
        public ContainerHookDecision onWindowOpen(ContainerWindowEvent event) {
            throw new AssertionError("unexpected open");
        }

        @Override
        public void onWindowClosed(int windowId, long now) {
            throw new AssertionError("unexpected close");
        }

        @Override
        public void onTransactionConfirmed(int id, short number, boolean accepted, long now) {
            throw new AssertionError("unexpected transaction");
        }
    }
}
