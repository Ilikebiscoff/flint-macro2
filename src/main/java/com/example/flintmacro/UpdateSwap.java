package com.example.flintmacro;

import java.io.IOException;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.zip.ZipFile;

/** Helper process: replaces the mod jar once the game has exited. Plain JDK only. */
public final class UpdateSwap {
    static final String TEMP = ".new", BACKUP = ".old"; // must not end in .jar

    public static void main(String[] a) {
        int code = 1;
        try {
            if (a.length == 3 && awaitExit(Long.parseLong(a[0]), 120)) {
                swap(Path.of(a[1]), Path.of(a[2]), 60);
                code = 0;
            }
        } catch (Throwable ignored) {
            // the old jar is still in place
        }
        System.exit(code);
    }

    static boolean awaitExit(long pid, int seconds) throws Exception {
        var process = ProcessHandle.of(pid);
        if (process.isEmpty()) return true;
        try {
            process.get().onExit().get(seconds, TimeUnit.SECONDS);
            return true;
        } catch (TimeoutException e) {
            return false;
        }
    }

    static void swap(Path staged, Path link, int attempts) throws Exception {
        Path target = link.toRealPath();
        if (!Files.isRegularFile(target)) throw new IOException("Not a file: " + target);
        Path temp = sibling(target, TEMP);
        try {
            Files.copy(staged, temp, StandardCopyOption.REPLACE_EXISTING);
            if (Files.mismatch(staged, temp) != -1) throw new IOException("Bad copy");
            try (ZipFile zip = new ZipFile(temp.toFile())) {
                if (zip.getEntry("fabric.mod.json") == null) throw new IOException("Not a mod jar");
            }
            for (int i = 1; ; i++) {
                try {
                    replace(temp, target);
                    return;
                } catch (IOException e) { // Windows keeps the jar locked for a moment
                    if (i >= attempts) throw e;
                    Thread.sleep(500);
                }
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void replace(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            replaceWithBackup(temp, target);
        }
    }

    static void replaceWithBackup(Path temp, Path target) throws IOException {
        Path backup = sibling(target, BACKUP);
        Files.move(target, backup, StandardCopyOption.REPLACE_EXISTING);
        try {
            Files.move(temp, target);
        } catch (IOException e) {
            Files.move(backup, target, StandardCopyOption.REPLACE_EXISTING);
            throw e;
        }
        try {
            Files.deleteIfExists(backup);
        } catch (IOException ignored) {
            // removed at next startup
        }
    }

    static Path sibling(Path target, String suffix) {
        return target.resolveSibling(target.getFileName() + suffix);
    }
}
