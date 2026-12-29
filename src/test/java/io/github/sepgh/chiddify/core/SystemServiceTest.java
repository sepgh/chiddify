package io.github.sepgh.chiddify.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.store.Paths;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What the files say. tests/e2e/service.sh installs them. */
class SystemServiceTest {
    static Paths paths(String home) {
        return Paths.of(Map.of("HOME", home));
    }

    @Test
    void theCoreRunsAsTheUserWithOneRight() {
        Map<Path, String> files = new SystemService("ann", paths("/home/ann")).files();
        assertEquals(Path.of("/etc/systemd/system/chiddify.service"), files.keySet().stream().toList().getLast());
        String unit = files.get(Path.of("/etc/systemd/system/chiddify.service"));
        for (String line : List.of("User=ann", "CapabilityBoundingSet=CAP_NET_ADMIN", "NoNewPrivileges=yes",
                "WorkingDirectory=/home/ann/.local/state/chiddify/core")) {
            assertTrue(unit.lines().toList().contains(line), line);
        }
        for (Map.Entry<Path, String> file : files.entrySet()) {
            // Only stopping the connection runs as root.
            assertEquals(file.getKey().endsWith("chiddify-undo.service") ? 1 : 0,
                    file.getValue().lines().filter(l -> l.startsWith("ExecStart=+")).count());
            assertFalse(file.getValue().contains("%"), file.getKey().toString());
        }
        String rule = files.get(Path.of("/etc/polkit-1/rules.d/50-chiddify.rules"));
        assertTrue(rule.contains("subject.user == \"ann\"") && rule.contains("[\"chiddify.service\", \"chiddify-undo.timer\", \"chiddify-undo.service\"]"));
        // Only the core may register a name server, not every program of this user.
        assertTrue(rule.contains("&& subject.user == \"ann\" && subject.system_unit == \"chiddify.service\""), rule);
    }

    @Test
    void refusesNamesThatSystemdOrPolkitCouldMisread() {
        for (String user : List.of("", "a b", "a\"", "a\nUser=root", "-a", "%n")) {
            assertThrows(Failure.class, () -> new SystemService(user, paths("/home/ann")), user);
        }
        for (String home : List.of("/home/a b", "/home/a%h", "/home/a\nUser=root", "/home/../etc", "/home/a;b")) {
            assertThrows(Failure.class, () -> new SystemService("ann", paths(home)), home);
        }
        new SystemService("ann.b-c_1", paths("/var/home/ann.b+c@d"));
    }

    @Test
    void belongsToOneUser(@TempDir Path units) throws IOException {
        assertFalse(SystemService.installed(units, paths("/home/ann")));
        Files.writeString(units.resolve("chiddify.service"), new SystemService("ann", paths("/home/ann")).files()
                .get(Path.of("/etc/systemd/system/chiddify.service")));
        assertTrue(SystemService.installed(units, paths("/home/ann")));
        assertFalse(SystemService.installed(units, paths("/home/bob")));
    }
}
