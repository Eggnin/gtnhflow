package com.gtnhflow.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Collections;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.input.Keyboard;

import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.task.TaskKernel;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.platform.diagnostics.BlackBoxDiagnosticsSink;
import com.gtnhflow.platform.diagnostics.DiagnosticsConfig;

final class ClientFocusTest {

    @Test
    void foregroundScreenMaintainsTicksWithoutDispatchAndPlayerChangeEndsOldSession(@TempDir Path root) {
        SimulatedClient game = new SimulatedClient();
        ClientPlatform.Clock clock = new ClientPlatform.Clock();
        try (BlackBoxDiagnosticsSink diagnostics = new BlackBoxDiagnosticsSink(DiagnosticsConfig.defaults(root))) {
            ClientPlatform platform = new ClientPlatform(clock, game, game, diagnostics);
            ClientSession<Object, Object> session = new ClientSession<>(platform, ignored -> {}, ignored -> {});
            Object world = new Object();
            Object player = new Object();
            WorldKey profile = new WorldKey(WorldKey.Mode.SINGLEPLAYER, "save", "player");
            session.observe(world, player, 0, () -> profile);
            platform.runtime.pluginLifecycleHost()
                .registerPlugin(new Stage1IntegrationTestHarness.MinimalPlugin("test"));
            TaskKernel kernel = platform.runtime.taskKernel();
            TaskId id = new TaskId("foreground-focus");
            kernel.submitTask(
                new Stage1IntegrationTestHarness.ScriptedTask(
                    id,
                    "test",
                    "test",
                    Collections.emptySet(),
                    view -> Optional.empty()));
            for (int key : new int[] { Keyboard.KEY_G, Keyboard.KEY_R, Keyboard.KEY_INSERT, Keyboard.KEY_F6,
                Keyboard.KEY_F9 }) {
                assertFalse(platform.observeKey(key, true));
                assertFalse(platform.observeKey(key, false));
            }
            platform.tick(false);
            platform.tick(false);
            assertEquals(
                0,
                platform.runtime.runtimePermitIssuer()
                    .activeLeaseCount());
            assertEquals(2L, clock.clientTick());
            assertEquals(
                TaskState.QUEUED,
                kernel.taskSnapshot(id)
                    .get()
                    .state());
            platform.tick(false);
            assertEquals(
                TaskState.QUEUED,
                kernel.taskSnapshot(id)
                    .get()
                    .state());
            platform.tick(true);
            assertEquals(
                TaskState.SUCCEEDED,
                kernel.taskSnapshot(id)
                    .get()
                    .state());
            Object previous = platform.perception.currentSessionId();
            session.observe(world, new Object(), 0, () -> profile);
            assertFalse(session.matches(world, player, 0));
            assertNotEquals(previous, platform.perception.currentSessionId());
            session.disconnect();
            assertFalse(session.owns(world));
            assertTrue(game.clicks.isEmpty());
            assertEquals(0, game.opens);
        }
    }
}
