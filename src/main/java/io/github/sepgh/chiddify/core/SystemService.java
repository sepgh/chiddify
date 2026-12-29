package io.github.sepgh.chiddify.core;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.store.Paths;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The connection as a system service, which TUN needs. An administrator installs it once for one user. The core still
 * runs as that user, with the right to change the network and no other, and the user may start and stop it.
 *
 * @param paths where that user's chiddify keeps its files
 */
public record SystemService(String user, Paths paths) {
    static final String UNIT = "chiddify.service";
    static final String UNDO = "chiddify-undo.timer";
    static final String UNDOING = "chiddify-undo.service";
    private static final String BOOT = "chiddify-boot.service";
    /** How long TUN stays on when nobody confirms it. It starts when the core is up, and is longer than the time to answer. */
    public static final int UNDO_SECONDS = 25;

    private static final Path UNITS = Path.of("/etc/systemd/system");
    private static final Path RULES = Path.of("/etc/polkit-1/rules.d");

    public SystemService {
        // These go into files that systemd and polkit read, where other characters could mean something.
        if (!user.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*")) {
            throw new Failure("the system service does not work with a user name like \"" + user + "\"");
        }
        for (Path path : List.of(paths.state(), paths.config())) {
            if (!path.toString().matches("(/[A-Za-z0-9_@+-][A-Za-z0-9._@+-]*|/\\.[A-Za-z0-9_@+-][A-Za-z0-9._@+-]*)+")) {
                throw new Failure("the system service does not work with a directory name like " + path);
            }
        }
    }

    /** Whether the service is installed for this user. */
    public static boolean installed(Paths paths) {
        return installed(UNITS, paths);
    }

    static boolean installed(Path units, Paths paths) {
        try {
            return Files.readAllLines(units.resolve(UNIT)).contains("WorkingDirectory=" + paths.core());
        } catch (IOException e) {
            return false;
        }
    }

    /** Whether it is installed, but as another version of chiddify wrote it. */
    public boolean outdated() {
        for (Map.Entry<Path, String> file : files().entrySet()) {
            // Only root can read polkit's directory on some systems.
            if (file.getKey().startsWith(UNITS)) {
                try {
                    if (!Files.readString(file.getKey()).equals(file.getValue())) {
                        return true;
                    }
                } catch (IOException e) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Every file of the service, with its text. */
    Map<Path, String> files() {
        String mark = "# Written by \"chiddify service install\". \"chiddify service uninstall\" removes it.\n";
        String who = "User=" + user + "\nEnvironment=XDG_STATE_HOME=" + paths.state().getParent() + " XDG_CONFIG_HOME="
                + paths.config().getParent() + "\n";
        Map<Path, String> files = new LinkedHashMap<>();
        // The service counts as installed when this file is there, so it is written last.
        Map<Path, String> last = new LinkedHashMap<>();
        // SELinux lets a service read a home directory only when it was started by a program from /usr/bin. env is one.
        // The second line tells this version's rule for polkit from older ones, because users cannot read that file everywhere.
        last.put(UNITS.resolve(UNIT), mark + """
                # Rule 2: the tunnel may register its name server.
                [Unit]
                Description=chiddify connection of %s
                After=network.target
                RequiresMountsFor=%s

                [Service]
                User=%s
                WorkingDirectory=%s
                ExecStart=/usr/bin/env /usr/lib/chiddify/hiddify-core srun -c %s
                Restart=on-failure
                RestartSec=1
                UMask=0077
                AmbientCapabilities=CAP_NET_ADMIN
                CapabilityBoundingSet=CAP_NET_ADMIN
                NoNewPrivileges=yes
                PrivateTmp=yes
                ProtectSystem=strict
                ReadWritePaths=%s
                """.formatted(user, paths.core(), user, paths.core(), paths.core().resolve("config.json"), paths.core()));
        files.put(UNITS.resolve(BOOT), mark + """
                [Unit]
                Description=Connect chiddify at boot, when its settings say so
                After=network.target
                RequiresMountsFor=%s

                [Service]
                Type=oneshot
                %sExecStart=/usr/bin/chiddify up --at-boot

                [Install]
                WantedBy=multi-user.target
                """.formatted(paths.state(), who));
        files.put(UNITS.resolve(UNDO), mark + """
                [Unit]
                Description=Turn chiddify's TUN mode off, because nobody confirmed it

                [Timer]
                OnActiveSec=%d
                AccuracySec=1
                RemainAfterElapse=no
                """.formatted(UNDO_SECONDS));
        files.put(UNITS.resolve(UNDOING), mark + """
                [Unit]
                Description=Turn chiddify's TUN mode off, because nobody confirmed it

                [Service]
                Type=oneshot
                %sExecStart=+/usr/bin/systemctl stop %s
                ExecStart=-/usr/bin/chiddify up
                """.formatted(who, UNIT));
        files.put(RULES.resolve("50-chiddify.rules"), mark.replace("#", "//") + """
                polkit.addRule(function(action, subject) {
                    if (action.id == "org.freedesktop.systemd1.manage-units" && subject.user == "%s"
                            && ["%s", "%s", "%s"].indexOf(action.lookup("unit")) >= 0
                            && ["start", "stop", "restart", "reset-failed"].indexOf(action.lookup("verb")) >= 0) {
                        return polkit.Result.YES;
                    }
                    // The core tells systemd-resolved to look names up through the tunnel. No other program may.
                    if (["org.freedesktop.resolve1.set-dns-servers", "org.freedesktop.resolve1.set-domains",
                            "org.freedesktop.resolve1.set-default-route"].indexOf(action.id) >= 0
                            && subject.user == "%s" && subject.system_unit == "%s") {
                        return polkit.Result.YES;
                    }
                });
                """.formatted(user, UNIT, UNDO, UNDOING, user, UNIT));
        files.putAll(last);
        return files;
    }

    /** Runs as root. */
    public void install() {
        if (!Files.isDirectory(RULES.getParent()) && !Files.isDirectory(Path.of("/usr/share/polkit-1"))) {
            throw new Failure("the system service needs polkit, and it is not installed; the package is called polkitd"
                    + " in Debian and polkit in Fedora");
        }
        if (Files.exists(UNITS.resolve(UNIT)) && !installed(paths)) {
            throw new Failure("the system service belongs to another user or another directory; that user can remove it with:"
                    + " chiddify service uninstall");
        }
        try {
            for (Map.Entry<Path, String> file : files().entrySet()) {
                Path place = file.getKey();
                Files.createDirectories(place.getParent());
                Path fresh = place.resolveSibling("." + place.getFileName() + ".new");
                Files.write(fresh, file.getValue().getBytes(StandardCharsets.UTF_8));
                Files.setPosixFilePermissions(fresh, PosixFilePermissions.fromString("rw-r--r--"));
                Files.move(fresh, place, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new Failure("cannot write the service: " + e.getMessage());
        }
        system("daemon-reload");
        system("enable", "--quiet", BOOT);
    }

    /** Runs as root. Works for whatever user it was installed for. Goes on after a problem, and reports the first one. */
    public static void uninstall() {
        List<Failure> problems = new ArrayList<>();
        if (Files.exists(UNITS.resolve(BOOT))) {
            attempt(problems, () -> system("disable", "--quiet", BOOT));
        }
        for (String unit : List.of(UNDO, UNDOING, UNIT)) {
            if (Files.exists(UNITS.resolve(unit))) {
                attempt(problems, () -> system("stop", unit));
            }
        }
        for (Path file : List.of(UNITS.resolve(BOOT), UNITS.resolve(UNDO), UNITS.resolve(UNDOING), UNITS.resolve(UNIT),
                RULES.resolve("50-chiddify.rules"))) {
            attempt(problems, () -> {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException e) {
                    throw new Failure("cannot remove " + file + ": " + e.getMessage());
                }
            });
        }
        attempt(problems, () -> system("daemon-reload"));
        if (!problems.isEmpty()) {
            throw problems.getFirst();
        }
    }

    private static void attempt(List<Failure> problems, Runnable step) {
        try {
            step.run();
        } catch (Failure e) {
            problems.add(e);
        }
    }

    private static void system(String... arguments) {
        CoreService.Finished finished = CoreService.systemctl(true, arguments);
        if (finished.exitCode() != 0) {
            throw new Failure("systemctl " + String.join(" ", arguments) + " failed: " + finished.output().strip());
        }
    }
}
