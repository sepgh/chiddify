package io.github.sepgh.chiddify.update;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.Version;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Installs packages, and keeps the previous one so that it can come back. The parts that change something run as
 * root, and trust nothing that a normal user can write: every package is copied to a directory that only root can
 * write, and checked there.
 */
public final class Installer {
    /** Gives a package file to the system. */
    public interface Packages {
        /** @return whether the package is installed now */
        boolean install(Path file, String version, boolean older);
    }

    private static final String NEW = ".new";

    private final Path store;
    private final String current;
    private final List<String> keys;
    private final PackageKind kind;
    private final Packages packages;

    public Installer() {
        this(PackageKind.here());
    }

    private Installer(PackageKind kind) {
        this(Path.of("/var/lib/chiddify"), Version.CURRENT, Version.UPDATE_KEYS, kind, new SystemPackages(kind));
    }

    Installer(Path store, String current, List<String> keys, PackageKind kind, Packages packages) {
        this.store = store;
        this.current = current;
        this.keys = keys;
        this.kind = kind;
        this.packages = packages;
    }

    /** Whether the installed version's package is kept and whole, which a later rollback needs. */
    public boolean keepsCurrent() {
        return whole(current);
    }

    private boolean whole(String version) {
        Path place = store.resolve(version);
        try {
            Release release = Release.read(small(place.resolve(version + ".json")), new byte[0], kind);
            try (InputStream in = Files.newInputStream(place.resolve(release.packageName()))) {
                return release.version().equals(version) && release.sha256()
                        .equals(Checksum.copy(in, OutputStream.nullOutputStream(), release.size()));
            }
        } catch (IOException | Failure e) {
            return false;
        }
    }

    /** The version that {@link #rollback} returns to. */
    public Optional<String> previous() {
        return versions().stream().filter(v -> Version.compare(v, current) < 0).max(Version::compare);
    }

    private List<String> versions() {
        if (!Files.isDirectory(store)) {
            return List.of();
        }
        try (Stream<Path> kept = Files.list(store)) {
            return kept.map(p -> p.getFileName().toString()).filter(Release::isVersion).toList();
        } catch (IOException e) {
            throw new Failure("cannot read " + store + ": " + e.getMessage());
        }
    }

    /**
     * Writes a release for {@link #install} to find.
     *
     * @param directory where its package already is
     */
    public static void describe(Release release, Path directory) throws IOException {
        Files.write(directory.resolve(release.version() + ".json"), release.json());
        Files.write(directory.resolve(release.version() + ".sig"), release.signature());
    }

    /** Installs a version from a directory. Runs as root. */
    public void install(Path from, String version) {
        if (!Release.isVersion(version) || Version.compare(version, current) <= 0) {
            throw new Failure("chiddify " + current + " is installed, and an update never goes back");
        }
        exclusively(() -> {
            // An interrupted update left these behind. They never ran, so nobody wants to return to them.
            for (String newer : versions()) {
                if (Version.compare(newer, current) > 0) {
                    delete(store.resolve(newer));
                }
            }
            if (!keepsCurrent() && Files.exists(from.resolve(current + ".json"))) {
                keep(from, current);
            }
            Path file = keep(from, version);
            if (!packages.install(file, version, false)) {
                delete(store.resolve(version));
                throw new Failure("the package was not installed; see the messages above");
            }
            tidy(version);
        });
    }

    /** Returns to the previous version. Runs as root. */
    public void rollback() {
        exclusively(() -> {
            String version = previous().orElseThrow(() -> new Failure("no earlier version is kept here"));
            // Its signature was checked when it came here. The key may have been replaced since then.
            if (!whole(version)) {
                throw new Failure("the kept package of " + version + " is damaged; install that version by hand");
            }
            Path file = store.resolve(version).resolve(kind.file(version));
            if (!packages.install(file, version, true)) {
                throw new Failure("the earlier package was not installed; see the messages above");
            }
            tidy(version);
        });
    }

    private interface Work {
        void run() throws IOException;
    }

    private void exclusively(Work work) {
        try {
            Files.createDirectories(store);
            Files.setPosixFilePermissions(store, PosixFilePermissions.fromString("rwxr-xr-x"));
            try (FileChannel channel = FileChannel.open(store.resolve(".lock"), StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE); FileLock lock = channel.tryLock()) {
                if (lock == null) {
                    throw new Failure("another update is running");
                }
                delete(store.resolve(NEW));
                try {
                    work.run();
                } finally {
                    delete(store.resolve(NEW));
                }
            }
        } catch (IOException e) {
            throw new Failure("cannot keep the package in " + store + ": " + e.getMessage());
        }
    }

    /** Copies a release into the store and checks the copy. */
    private Path keep(Path from, String version) throws IOException {
        Path copy = Files.createDirectory(store.resolve(NEW));
        Release release = Release.verified(small(from.resolve(version + ".json")), small(from.resolve(version + ".sig")), keys,
                kind);
        if (!release.version().equals(version)) {
            throw new Failure("this is version " + release.version() + ", not " + version);
        }
        String sum;
        try (InputStream in = Files.newInputStream(from.resolve(release.packageName()));
                OutputStream out = Files.newOutputStream(copy.resolve(release.packageName()))) {
            sum = Checksum.copy(in, out, release.size());
        }
        if (!sum.equals(release.sha256())) {
            throw new Failure("the package " + version + " is not the one that was signed, so it is not used");
        }
        describe(release, copy);
        try (Stream<Path> files = Files.list(copy)) {
            for (Path file : files.toList()) {
                Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
                save(file);
            }
        }
        Files.setPosixFilePermissions(copy, PosixFilePermissions.fromString("rwxr-xr-x"));
        Path place = store.resolve(version);
        delete(place);
        Files.move(copy, place);
        save(store);
        return place.resolve(release.packageName());
    }

    /** Makes sure that a file or directory survives a power loss. */
    private static void save(Path file) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            channel.force(true);
        }
    }

    private static byte[] small(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            return in.readNBytes(256 * 1024);
        }
    }

    /** Keeps the installed version and the newest one before it. */
    private void tidy(String installed) throws IOException {
        Optional<String> before = versions().stream().filter(v -> Version.compare(v, installed) < 0).max(Version::compare);
        for (String version : versions()) {
            if (!version.equals(installed) && !version.equals(before.orElse(null))) {
                delete(store.resolve(version));
            }
        }
    }

    private static void delete(Path directory) throws IOException {
        if (!Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (Stream<Path> files = Files.walk(directory)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(file);
            }
        }
    }
}
