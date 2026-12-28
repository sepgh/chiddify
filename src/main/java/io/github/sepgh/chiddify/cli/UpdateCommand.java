package io.github.sepgh.chiddify.cli;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.Text;
import io.github.sepgh.chiddify.Units;
import io.github.sepgh.chiddify.Version;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.store.Paths;
import io.github.sepgh.chiddify.store.SafeFiles;
import io.github.sepgh.chiddify.update.Installer;
import io.github.sepgh.chiddify.update.PackageKind;
import io.github.sepgh.chiddify.update.Release;
import io.github.sepgh.chiddify.update.ReleaseSite;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * {@code chiddify update}. The user's part looks, checks, asks and downloads. Only the last step runs as root: the
 * installed program starts itself again through sudo, and checks everything once more.
 */
final class UpdateCommand {
    /** Not for people, so the help does not list it. */
    static final String AS_ROOT = "update-as-root";

    private final Paths paths;
    private final InputStream in;
    private final Out out;
    private final Supplier<ReleaseSite> site;
    private final Installer installer;
    private final BooleanSupplier connected;

    UpdateCommand(Paths paths, InputStream in, Out out, Supplier<ReleaseSite> site, Installer installer,
            BooleanSupplier connected) {
        this.paths = paths;
        this.in = in;
        this.out = out;
        this.site = site;
        this.installer = installer;
        this.connected = connected;
    }

    int update(Arguments arguments) {
        arguments.none();
        boolean check = arguments.has("--check");
        if (check && arguments.has("--rollback") || check && arguments.has("--yes") || !check && arguments.has("--json")) {
            throw arguments.usage("these options do not go together");
        }
        if (arguments.has("--rollback")) {
            return rollback(arguments.has("--yes"));
        }
        ReleaseSite releases = site.get();
        Optional<Release> found = releases.newest();
        boolean newer = found.isPresent() && Version.compare(found.get().version(), Version.CURRENT) > 0;
        if (check && arguments.has("--json")) {
            out.json(Json.object("installed", Version.CURRENT, "newest", found.map(Release::version).orElse(null),
                    "update", newer, "date", found.map(Release::date).orElse(null), "core",
                    found.map(Release::core).orElse(null), "notes", found.map(Release::notes).orElse(null)));
            return 0;
        }
        if (!newer) {
            out.line(found.isEmpty() ? "There is no signed release yet. You have " + Version.CURRENT + "."
                    : "chiddify " + Version.CURRENT + " is the newest version.");
            return 0;
        }
        Release release = found.get();
        show(release);
        if (check) {
            out.note("Install it with: chiddify update");
            return 0;
        }
        fromPackage();
        if (!agreed("Install it now?", arguments.has("--yes"))) {
            return 0;
        }
        return install(releases, release);
    }

    private void show(Release release) {
        out.line(out.paint(Out.ACCENT, "chiddify " + Text.clean(release.version())) + " is available, from "
                + Text.clean(release.date()) + ". You have " + Version.CURRENT + ".");
        out.line("It comes with hiddify-core " + Text.clean(release.core()) + ". Download: " + Units.bytes(release.size()) + ".");
        if (!release.notes().isBlank()) {
            out.line("");
            release.notes().strip().lines().forEach(line -> out.line("  " + Text.clean(line)));
            out.line("");
        }
    }

    private boolean agreed(String question, boolean yes) {
        if (yes) {
            return true;
        }
        if (!out.terminal()) {
            throw new Failure("nobody can answer here; to install without a question, add --yes");
        }
        if (!out.agrees(question, in)) {
            out.line("Nothing was changed.");
            return false;
        }
        return true;
    }

    private int install(ReleaseSite releases, Release release) {
        Path directory = paths.updates();
        try {
            SafeFiles.directory(directory);
            clear(directory, List.of(release.packageName(), release.kind().file(Version.CURRENT)));
            if (!installer.keepsCurrent()) {
                keepCurrent(releases, directory);
            }
            download(releases, release, directory);
        } catch (IOException e) {
            throw new Failure("cannot write to " + directory + ": " + e.getMessage());
        }
        try {
            asRoot("install", directory.toString(), release.version());
        } catch (Failure e) {
            if (e.exitCode() != Failure.NEEDS_ELEVATION) {
                clear(directory, List.of());
            }
            throw e;
        }
        clear(directory, List.of());
        done(release.version());
        return 0;
    }

    /** A rollback must work without a network, so the installed version's package is fetched while there is one. */
    private void keepCurrent(ReleaseSite releases, Path directory) throws IOException {
        try {
            Optional<Release> current = releases.version(Version.CURRENT);
            if (current.isPresent()) {
                out.note("Keeping " + Version.CURRENT + " too, so that you can return to it.");
                download(releases, current.get(), directory);
                return;
            }
            out.note("There is no release of " + Version.CURRENT + ", so you cannot return to it later.");
        } catch (Failure e) {
            out.note(Version.CURRENT + " cannot be kept, so you cannot return to it later: " + e.getMessage());
        }
    }

    private void download(ReleaseSite releases, Release release, Path directory) throws IOException {
        int all = (int) (release.size() / 1_000_000) + 1;
        try {
            releases.download(release, directory, n -> out.progress((int) (n / 1_000_000), all, "MB"));
        } finally {
            out.progress(all, all, "MB");
        }
        Installer.describe(release, directory);
    }

    private int rollback(boolean yes) {
        fromPackage();
        String version = installer.previous().orElseThrow(() -> new Failure("no earlier version is kept here"));
        out.line("You have chiddify " + Version.CURRENT + ". The version before it was " + version + ".");
        if (!agreed("Return to " + version + "?", yes)) {
            return 0;
        }
        asRoot("rollback");
        done(version);
        return 0;
    }

    private void done(String version) {
        out.line(out.paint(Out.SUCCESS, "chiddify " + version + " is installed."));
        if (connected.getAsBoolean()) {
            out.note("The connection still uses the old core. To use the new one: chiddify restart");
        }
    }

    private static void clear(Path directory, List<String> except) {
        File[] files = directory.toFile().listFiles();
        for (File file : files == null ? new File[0] : files) {
            if (!except.contains(file.getName())) {
                file.delete();
            }
        }
    }

    private static void fromPackage() {
        try {
            if (Path.of("/proc/self/exe").toRealPath().equals(Path.of(Elevated.PROGRAM))) {
                return;
            }
        } catch (IOException e) {
            // Then it is not the installed program either.
        }
        throw new Failure("only the installed package can update itself; this is another copy of chiddify");
    }

    private void asRoot(String... what) {
        List<String> all = new ArrayList<>(List.of(AS_ROOT));
        all.addAll(List.of(what));
        Elevated.run(out, "update", "Try again; if that fails, repair it with: " + PackageKind.here().repair(), all);
    }

    /** The part behind sudo. */
    int asRoot(List<String> what) {
        return Elevated.asRoot("update", () -> {
            out.note("Installing. This waits up to a minute when another program is installing packages.");
            if (what.size() == 3 && what.getFirst().equals("install")) {
                installer.install(Path.of(what.get(1)), what.get(2));
            } else if (what.equals(List.of("rollback"))) {
                installer.rollback();
            } else {
                throw new Failure("this is a part of: chiddify update");
            }
        });
    }
}
