package com.gtnhflow.platform.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LogDirectoryTest {
    @Test
    void reportsInvalidDirectoryOffClientThread(@TempDir Path temp) throws Exception {
        Thread caller = Thread.currentThread();
        CompletableFuture<Boolean> completed = new CompletableFuture<>();
        LogDirectory.open(temp.toFile(), Optional.of("relative"),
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
