package com.gtnhflow.platform.diagnostics;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.List;

/**
 * Local-filesystem abstraction used strictly on the asynchronous diagnostics writer thread.
 * Allows deterministic disk-failure injection in tests without OS-specific permission hacks.
 */
public interface DiagnosticsFileSystem {

    void createDirectories(Path directory) throws IOException;

    OutputStream openAppend(Path file) throws IOException;

    void writeBytes(Path file, byte[] content) throws IOException;

    byte[] readBytes(Path file) throws IOException;

    boolean exists(Path path);

    boolean isDirectory(Path path);

    List<Path> listDirectories(Path parent) throws IOException;

    long directorySizeBytes(Path directory) throws IOException;

    void deleteRecursively(Path directory) throws IOException;
}
