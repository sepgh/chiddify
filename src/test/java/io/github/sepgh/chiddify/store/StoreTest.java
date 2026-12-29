package io.github.sepgh.chiddify.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.model.Profile;
import io.github.sepgh.chiddify.model.Rejected;
import io.github.sepgh.chiddify.model.Server;
import io.github.sepgh.chiddify.model.State;
import io.github.sepgh.chiddify.model.Usage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StoreTest {
    @TempDir Path home;
    Paths paths;

    @BeforeEach
    void setUp() {
        paths = Paths.of(Map.of("HOME", home.toString()));
    }

    static Server server(String id, String name) {
        return new Server(id, name, false, Json.object("type", "vless", "server", "192.0.2.1", "server_port", 443L),
                null, false, false);
    }

    static Profile profile(String id, Server... servers) {
        return new Profile(id, "Main", "https://example.com/sub", null, 12, true, List.of(servers),
                List.of(new Rejected("foo", "unknown")), new Usage(1, 2, 3, 4), null, null, 5, 6, null);
    }

    @Test
    void xdgDirectories() {
        Paths p = Paths.of(Map.of("HOME", "/h", "XDG_CONFIG_HOME", "/c", "XDG_STATE_HOME", "relative"));
        assertEquals(Path.of("/c/chiddify/settings.conf"), p.settingsFile());
        assertEquals(Path.of("/h/.local/state/chiddify/state.json"), p.stateFile());
    }

    @Test
    void filesArePrivateAndReplacedWhole() throws Exception {
        Path file = home.resolve("a/b/secret");
        SafeFiles.write(file, "a long first text");
        SafeFiles.write(file, "short");
        assertEquals("short", Files.readString(file));
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.getParent())));
        try (var left = Files.list(file.getParent())) {
            assertEquals(1, left.count());
        }
    }

    @Test
    void stateSurvives() {
        StateStore store = new StateStore(paths);
        assertEquals(State.empty(), store.read());
        State saved = store.update(s -> s.withProfile(profile("p", server("s1", "One"))).withSelected("s1").withMode("global"));
        assertEquals(saved, new StateStore(paths).read());
        assertEquals("s1", saved.selected());
    }

    @Test
    void lostSelectionBecomesAuto() {
        State state = State.empty().withProfile(profile("p", server("s1", "One"))).withSelected("s1");
        assertEquals("s1", state.withProfile(profile("p", server("s1", "One"), server("s2", "Two"))).selected());
        assertEquals(State.AUTO, state.withProfile(profile("p", server("s2", "Two"))).selected());
        assertEquals(State.AUTO, state.withoutProfile("p").selected());
        assertEquals(State.AUTO, state.withProfile(state.profiles().getFirst().withEnabled(false)).selected());
    }

    @Test
    void newerOrDamagedDataIsLeftAlone() throws Exception {
        for (String text : List.of("{\"format\": 99}", "{ damaged")) {
            SafeFiles.write(paths.stateFile(), text);
            assertThrows(Failure.class, () -> new StateStore(paths).update(s -> s));
            assertEquals(text, Files.readString(paths.stateFile()));
        }
    }

    @Test
    void settings() throws Exception {
        assertEquals(Settings.DEFAULT, Settings.read(paths.settingsFile()));
        SafeFiles.write(paths.settingsFile(), "# mine\nport = 3000\n\nallow_lan=yes\ntest_url = https://a.test/x?y=z\n");
        Settings s = Settings.read(paths.settingsFile());
        assertEquals(3000, s.port());
        assertTrue(s.allowLan());
        assertEquals("https://a.test/x?y=z", s.testUrl());
        for (String bad : List.of("port = 80", "prot = 3000", "port", "allow_lan = maybe", "remote_dns = x", "remote_dns = system", "direct_dns = Quad", "test_url = file:///x", "test_url = http://a.test/")) {
            SafeFiles.write(paths.settingsFile(), "\n" + bad + "\n");
            Failure failure = assertThrows(Failure.class, () -> Settings.read(paths.settingsFile()), bad);
            assertTrue(failure.getMessage().contains("line 2"), failure.getMessage());
        }
    }
}
