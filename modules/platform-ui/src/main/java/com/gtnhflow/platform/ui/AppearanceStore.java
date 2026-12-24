package com.gtnhflow.platform.ui;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.gtnhflow.api.publicapi.service.ConfigScope;
import com.gtnhflow.api.publicapi.service.ConfigSnapshot;

/** One ordered writer for global display preferences. Only immutable values cross the thread boundary. */
final class AppearanceStore {
    static final String NAMESPACE = "platform.display";
    private final Path file;
    private final ExecutorService io = Executors.newSingleThreadExecutor(job -> {
        Thread thread = new Thread(job, "GTNH Flow - display settings");
        thread.setDaemon(true);
        return thread;
    });

    AppearanceStore(Path file) { this.file = file; }

    CompletableFuture<ConfigSnapshot> load() {
        return CompletableFuture.supplyAsync(() -> {
            Properties properties = new Properties();
            if (Files.notExists(file)) return null;
            try (InputStream input = Files.newInputStream(file)) {
                properties.load(input);
                if (!"1".equals(properties.getProperty("version"))) {
                    throw new IllegalArgumentException("Unknown display format");
                }
                Map<String, String> values = new LinkedHashMap<>();
                for (String key : new String[] { "day", "hud", "filled", "locked", "west", "east" }) {
                    String value = properties.getProperty(key);
                    if (value != null) values.put(key, value);
                }
                return new ConfigSnapshot(1, ConfigScope.GLOBAL, null, NAMESPACE, values);
            } catch (IOException failure) {
                throw new java.io.UncheckedIOException(failure);
            }
        }, io);
    }

    CompletableFuture<Void> save(ConfigSnapshot snapshot) {
        return CompletableFuture.runAsync(() -> {
            Properties properties = new Properties();
            properties.putAll(snapshot.entries());
            properties.setProperty("version", Integer.toString(snapshot.formatVersion()));
            try {
                Files.createDirectories(file.getParent());
                Path temporary = Files.createTempFile(file.getParent(), "display-", ".tmp");
                try {
                    try (OutputStream output = Files.newOutputStream(temporary)) {
                        properties.store(output, "GTNH Flow");
                    }
                    Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(temporary);
                }
            } catch (IOException failure) {
                throw new java.io.UncheckedIOException(failure);
            }
        }, io);
    }

    void close() { io.shutdown(); }
}
