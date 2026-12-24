package com.gtnhflow.platform.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.input.Keyboard;

import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthSnapshot;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthState;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.platform.ui.ConsoleModel.Page;

class ConsoleClientTest {
    private static final ScreenKeys DEFAULTS =
        new ScreenKeys(() -> Keyboard.KEY_G, () -> Keyboard.KEY_R);

    @Test
    void onlyEscapePausesAndKeyboardCannotConfirm() {
        ScreenKeys custom = new ScreenKeys(() -> Keyboard.KEY_F6, () -> Keyboard.KEY_INSERT);
        assertNull(custom.shortcut(Page.DEVICES, true, Keyboard.KEY_END, false));
        assertNull(custom.shortcut(Page.DEVICES, true, Keyboard.KEY_G, false));
        assertEquals("close", custom.shortcut(Page.DEVICES, false, Keyboard.KEY_F6, false));
        assertEquals("page:RESTRICTIONS", custom.shortcut(Page.DEVICES, false, Keyboard.KEY_INSERT, false));
        assertEquals("page:RESTRICTIONS", custom.shortcut(Page.DEVICES, false, Keyboard.KEY_R, false));
        ScreenKeys unbound = new ScreenKeys(() -> -99, () -> 0);
        assertNull(unbound.shortcut(Page.DEVICES, false, 0, false));
        assertNull(unbound.shortcut(Page.DEVICES, false, -99, false));
        assertEquals("escape", key(Page.TASKS, true, Keyboard.KEY_ESCAPE));
        assertEquals("escape", key(Page.TASKS, false, Keyboard.KEY_ESCAPE));
        assertEquals("close", key(Page.TASKS, false, Keyboard.KEY_G));
        assertNull(key(Page.TASKS, true, Keyboard.KEY_RETURN));
        assertNull(key(Page.TASKS, true, Keyboard.KEY_R));
        assertEquals("page:RESTRICTIONS", key(Page.TASKS, false, Keyboard.KEY_R));
        assertEquals("page:OVERVIEW", key(Page.PLUGINS, false, Keyboard.KEY_TAB));
        Page[] tabs = {Page.OVERVIEW, Page.STORAGE, Page.TASKS, Page.DEVICES};
        for (int i = 0; i < tabs.length; i++) {
            assertEquals("page:" + tabs[(i + 1) % 4], key(tabs[i], false, Keyboard.KEY_TAB));
            assertEquals("page:" + tabs[(i + 3) % 4], DEFAULTS.shortcut(tabs[i], false, Keyboard.KEY_TAB, true));
        }
        assertEquals("prev", key(Page.DEVICES, false, Keyboard.KEY_PRIOR));
        assertEquals("prev", key(Page.STORAGE, false, Keyboard.KEY_UP));
        assertNull(key(Page.DEVICES, false, Keyboard.KEY_HOME));
        assertNull(key(Page.DEVICES, false, Keyboard.KEY_LEFT));
        assertEquals("prev", key(Page.TASKS, false, Keyboard.KEY_UP));
        assertEquals("next", key(Page.RESTRICTIONS, false, Keyboard.KEY_NEXT));
    }

    private static String key(Page page, boolean confirming, int key) {
        return DEFAULTS.shortcut(page, confirming, key, false);
    }

    @Test
    void hudOnlyShowsRelevantStateWithinSession() {
        ConsoleModel.State state = new ConsoleModel.State();
        state.hudEnabled = true;
        assertNull(ConsoleHud.label(new ConsoleModel(state)));
        state.session = new SessionId("demo");
        state.health = new DiagnosticsHealthSnapshot(DiagnosticsHealthState.HEALTHY, 0, 100, 0, "");
        assertEquals("GTNH Flow  空闲", ConsoleHud.label(new ConsoleModel(state)));
        state.hudEnabled = false;
        assertNull(ConsoleHud.label(new ConsoleModel(state)));
        state.health = new DiagnosticsHealthSnapshot(DiagnosticsHealthState.HEALTHY, 0, 100, 3, "");
        assertEquals("GTNH Flow  日志缺口 3", ConsoleHud.label(new ConsoleModel(state)));
        state.stopped = true;
        assertTrue(ConsoleHud.label(new ConsoleModel(state)).contains("急停"));
        state.stopped = false;
        state.tasks = Collections.singletonList(new TaskSnapshot(new TaskId("one"), TaskGeneration.INITIAL,
            "example", TaskState.WAITING, "", null, null, 0));
        assertTrue(ConsoleHud.label(new ConsoleModel(state)).contains("任务 1"));
        state.tasks = Collections.singletonList(new TaskSnapshot(new TaskId("one"), TaskGeneration.INITIAL,
            "example", TaskState.PAUSED, "", null, null, 0));
        assertTrue(ConsoleHud.label(new ConsoleModel(state)).contains("已暂停 1"));
        state.health = new DiagnosticsHealthSnapshot(DiagnosticsHealthState.WRITE_FAILED, 0, 100, 2, "");
        assertTrue(ConsoleHud.label(new ConsoleModel(state)).contains("诊断异常"));
    }

    @Test
    void reportsInvalidDirectoryOffClientThread(@TempDir Path temp) throws Exception {
        Thread caller = Thread.currentThread();
        CompletableFuture<Boolean> completed = new CompletableFuture<>();
        ConsoleClient.openLogDirectory(temp.toFile(), Optional.of("relative"),
            message -> completed.complete(Thread.currentThread() != caller && message.contains("失败")));
        assertTrue(completed.get(5, TimeUnit.SECONDS));
    }

    @Test
    void rejectsExternalDirectoryThroughLink(@TempDir Path temp) throws Exception {
        Path root = Files.createDirectory(temp.resolve("logs"));
        Path outside = Files.createDirectory(temp.resolve("outside"));
        Path link = root.resolve("linked");
        try {
            Files.createSymbolicLink(link, outside);
        } catch (UnsupportedOperationException | java.nio.file.FileSystemException unsupported) {
            // Windows may forbid symbolic links for ordinary users. A junction also maps an
            // in-root name to an external directory and is available without elevation on NTFS.
            org.junit.jupiter.api.Assumptions.assumeTrue(java.io.File.separatorChar == '\\', unsupported.toString());
            ProcessBuilder junction = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive",
                "-Command", "New-Item -ItemType Junction -Path $env:FLOW_TEST_LINK -Target $env:FLOW_TEST_TARGET"
                    + " -ErrorAction Stop | Out-Null");
            junction.environment().put("FLOW_TEST_LINK", link.toString());
            junction.environment().put("FLOW_TEST_TARGET", outside.toString());
            Process process = junction.start();
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new AssertionError("创建测试目录联接超时");
            }
            assertEquals(0, process.exitValue());
        }
        try {
            assertTrue(Files.isSameFile(link, outside));
            assertThrows(IOException.class, () -> LogDirectory.resolve(root, Optional.of(link.toString())));
        } finally {
            Files.deleteIfExists(link);
        }
    }

    @Test
    void onlyExistingDirectoriesInsideLogRootCanOpen(@TempDir Path temp) throws IOException {
        Path root = Files.createDirectory(temp.resolve("logs"));
        Path folder = Files.createDirectories(root.resolve("world-sessions").resolve("session"));
        Path outside = Files.createDirectory(temp.resolve("logs-other"));
        Path file = Files.createFile(folder.resolve("timeline.jsonl"));
        assertEquals(root.toRealPath(), LogDirectory.resolve(root, Optional.empty()));
        assertEquals(folder.toRealPath(), LogDirectory.resolve(root, Optional.of(folder.toString())));
        for (String invalid : new String[] { "relative", file.toString(), outside.toString(),
            folder.resolve("..").toString(), root.resolve("missing").toString() }) {
            assertThrows(IOException.class, () -> LogDirectory.resolve(root, Optional.of(invalid)));
        }
    }
}
