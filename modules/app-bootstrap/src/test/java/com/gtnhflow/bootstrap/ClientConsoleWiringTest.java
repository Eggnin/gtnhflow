package com.gtnhflow.bootstrap;

import static com.gtnhflow.bootstrap.ClientShortcuts.choose;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Collections;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import net.minecraft.client.settings.KeyBinding;
import net.minecraftforge.client.ClientCommandHandler;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.input.Keyboard;

import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.task.TaskKernel;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.platform.diagnostics.BlackBoxDiagnosticsSink;
import com.gtnhflow.platform.diagnostics.DiagnosticsConfig;

final class ClientConsoleWiringTest {

    @Test
    void bindingsRespectForeignOwnersAndReserveEscapeOnly() {
        KeyBinding existing = new KeyBinding("occupied", Keyboard.KEY_G, "test");
        KeyBinding stream = new KeyBinding("stream", Keyboard.KEY_F6, "test");
        KeyBinding[] all = { existing, stream };
        assertEquals(Keyboard.KEY_G, choose(all, existing, Keyboard.KEY_G));
        assertEquals(Keyboard.KEY_F9, choose(all, null, Keyboard.KEY_G, Keyboard.KEY_F6, Keyboard.KEY_F9));
        assertEquals(Keyboard.KEY_NONE, choose(all, null, Keyboard.KEY_G, Keyboard.KEY_F6, Keyboard.KEY_ESCAPE));
        assertEquals(Keyboard.KEY_G, existing.getKeyCode());
        assertEquals(Keyboard.KEY_INSERT, choose(all, null, Keyboard.KEY_G, Keyboard.KEY_INSERT));
        assertEquals(Keyboard.KEY_END, choose(all, null, 0, 256, Keyboard.KEY_END));
    }

    @Test
    void forgeConsumesTheLocalCommandBeforeChatCanSendIt() {
        AtomicInteger calls = new AtomicInteger();
        ClientCommandHandler handler = new ClientCommandHandler();
        handler.registerCommand(new ClientConsoleCommand(sender -> calls.incrementAndGet()));
        assertEquals(1, handler.executeCommand(null, "/gtnhflow"));
        assertEquals(1, handler.executeCommand(null, "/gtnhflow ignored"));
        assertEquals(0, handler.executeCommand(null, "/gtnhflowother"));
        assertEquals(1, calls.get());
    }

    @Test
    void focusedConsoleMaintainsTicksButDoesNotAdvanceTasksAndDropsOldPlayerState(@TempDir Path root) {
        SimulatedClient game = new SimulatedClient();
        ClientPlatform.Clock clock = new ClientPlatform.Clock();
        try (BlackBoxDiagnosticsSink diagnostics = new BlackBoxDiagnosticsSink(DiagnosticsConfig.defaults(root))) {
            ClientPlatform platform = new ClientPlatform(clock, game, game, diagnostics, root.toFile());
            ClientSession<Object, Object> session = new ClientSession<>(platform, ignored -> {}, ignored -> {});
            Object world = new Object();
            Object player = new Object();
            WorldKey profile = new WorldKey(WorldKey.Mode.SINGLEPLAYER, "save", "player");
            session.observe(world, player, 0, () -> profile);
            platform.runtime.pluginLifecycleHost()
                .registerPlugin(new Stage1IntegrationTestHarness.MinimalPlugin("test"));
            TaskKernel kernel = platform.runtime.taskKernel();
            TaskId id = new TaskId("console-focus");
            kernel.submitTask(
                new Stage1IntegrationTestHarness.ScriptedTask(
                    id,
                    "test",
                    "test",
                    Collections.emptySet(),
                    view -> Optional.empty()));
            platform.console.open(false);
            platform.tick(false);
            platform.tick(false);
            assertEquals(
                0,
                platform.runtime.runtimePermitIssuer()
                    .activeLeaseCount());
            assertEquals(2L, platform.console.model().tick);
            assertEquals(
                TaskState.QUEUED,
                kernel.taskSnapshot(id)
                    .get()
                    .state());
            platform.console.close();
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
            platform.console.open(true);
            Object previous = platform.console.model().session;
            session.observe(world, new Object(), 0, () -> profile);
            assertFalse(session.matches(world, player, 0));
            assertNotEquals(previous, platform.console.model().session);
            assertFalse(platform.console.isOpen());
            platform.console.open(false);
            session.disconnect();
            assertFalse(platform.console.isOpen());
            assertTrue(game.clicks.isEmpty());
            assertEquals(0, game.opens);
        }
    }
}
