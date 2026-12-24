package com.gtnhflow.platform.ui;

import java.awt.Desktop;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/** No file operations, desktop initialisation or shell calls on the game thread. */
final class LogDirectory {
    private LogDirectory() {}

    static void open(File root, Optional<String> active, Consumer<String> feedback) {
        Thread worker = new Thread(() -> {
            String message;
            try {
                Path directory = resolve(root.toPath(), active);
                Desktop.getDesktop().open(directory.toFile());
                message = "已请求打开日志目录";
            } catch (IOException | RuntimeException | LinkageError failure) {
                Logger.getLogger(LogDirectory.class.getName()).log(Level.WARNING, "打开日志目录失败", failure);
                message = "打开失败，请查看 logs/gtnhflow（" + failure.getClass().getSimpleName() + "）";
            }
            feedback.accept(message);
        }, "GTNH Flow - open logs");
        worker.setDaemon(true);
        worker.start();
    }

    static Path resolve(Path root, Optional<String> active) throws IOException {
        Path base = root.toAbsolutePath().normalize();
        Path target = active.map(Paths::get).orElse(base);
        if (!target.isAbsolute() || !target.equals(target.normalize()) || !target.startsWith(base)) {
            throw new IOException("日志目录路径无效");
        }
        // Reject mapped components before following them, including Windows directory junctions.
        requireDirectory(base);
        Path current = base;
        for (Path part : base.relativize(target)) {
            current = current.resolve(part);
            requireDirectory(current);
        }
        Path realBase = base.toRealPath();
        Path realTarget = target.toRealPath();
        if (!realTarget.startsWith(realBase)) {
            throw new IOException("目标不是日志根目录内的文件夹");
        }
        return realTarget;
    }

    private static void requireDirectory(Path directory) throws IOException {
        BasicFileAttributes attributes = Files.readAttributes(
            directory, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attributes.isDirectory() || attributes.isOther() || attributes.isSymbolicLink()) {
            throw new IOException("日志目录必须是本地文件夹");
        }
    }
}
