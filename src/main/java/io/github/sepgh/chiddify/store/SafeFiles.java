package io.github.sepgh.chiddify.store;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Files hold credentials: only the user may read them, and a write is all or nothing. */
public final class SafeFiles {
    private static final Set<PosixFilePermission> FILE = PosixFilePermissions.fromString("rw-------");
    private static final Set<PosixFilePermission> DIRECTORY = PosixFilePermissions.fromString("rwx------");

    private static final String PREFIX = ".new-";
    /** Temporary files that exist now. They go away with the program, even when a signal ends it. */
    private static final Set<Path> LIVE = ConcurrentHashMap.newKeySet();

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> LIVE.forEach(f -> f.toFile().delete())));
    }

    private SafeFiles() {}

    /** Deletes a temporary file. */
    public static void delete(Path file) {
        if (file != null) {
            file.toFile().delete();
            LIVE.remove(file);
        }
    }

    /** Deletes what a killed or crashed program left behind. Nothing uses such a file for an hour. */
    public static void sweep(Path directory) {
        long old = System.currentTimeMillis() - 3_600_000;
        File[] files = directory.toFile().listFiles((d, name) -> name.startsWith(PREFIX));
        for (File file : files == null ? new File[0] : files) {
            if (file.lastModified() < old) {
                file.delete();
            }
        }
    }

    public static void directory(Path directory) throws IOException {
        Files.createDirectories(directory, PosixFilePermissions.asFileAttribute(DIRECTORY));
        Files.setPosixFilePermissions(directory, DIRECTORY);
    }

    public static void write(Path file, String text) throws IOException {
        write(file, text.getBytes(StandardCharsets.UTF_8));
    }

    public static void write(Path file, byte[] content) throws IOException {
        directory(file.getParent());
        Path temporary = temporary(file.getParent(), content);
        try {
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            delete(temporary);
        }
    }

    /** Writes a file of the user's own, which may be a link to one that they keep somewhere else. */
    public static void writeOwn(Path file, String text) throws IOException {
        if (!Files.isSymbolicLink(file)) {
            write(file, text);
            return;
        }
        Path real = file.toRealPath();
        // That directory is not chiddify's, so it keeps its permissions.
        Path temporary = Files.createTempFile(real.getParent(), PREFIX, null, PosixFilePermissions.asFileAttribute(FILE));
        LIVE.add(temporary);
        try {
            Files.writeString(temporary, text);
            Files.setPosixFilePermissions(temporary, Files.getPosixFilePermissions(real));
            Files.move(temporary, real, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            delete(temporary);
        }
    }

    /** A new private file in a directory, which the caller deletes with {@link #delete}. */
    public static Path temporary(Path directory, String text) throws IOException {
        return temporary(directory, text.getBytes(StandardCharsets.UTF_8));
    }

    private static Path temporary(Path directory, byte[] content) throws IOException {
        directory(directory);
        Path file = Files.createTempFile(directory, PREFIX, null, PosixFilePermissions.asFileAttribute(FILE));
        LIVE.add(file);
        try (FileChannel channel = FileChannel.open(file, EnumSet.of(StandardOpenOption.WRITE))) {
            ByteBuffer bytes = ByteBuffer.wrap(content);
            while (bytes.hasRemaining()) {
                channel.write(bytes);
            }
            channel.force(true);
        } catch (IOException e) {
            delete(file);
            throw e;
        }
        return file;
    }
}
