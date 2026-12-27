package io.github.sepgh.chiddify.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.sepgh.chiddify.RealCore;
import io.github.sepgh.chiddify.Text;
import io.github.sepgh.chiddify.Units;
import io.github.sepgh.chiddify.json.Json;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CommandsTest {
    static final String ID = "11111111-2222-3333-4444-555555555555";

    @TempDir Path home;
    Map<String, String> env;
    String out;
    String err;
    String input = "";
    boolean terminal;

    @BeforeEach
    void setUp() {
        env = new HashMap<>(Map.of("HOME", home.toString(), "CHIDDIFY_CORE", RealCore.path().toString(), "CHIDDIFY_UNIT",
                "chiddify-test-none"));
    }

    int run(String... args) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        int code = Main.run(List.of(args), env, new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(o, true, StandardCharsets.UTF_8), new PrintStream(e, true, StandardCharsets.UTF_8), terminal);
        out = o.toString(StandardCharsets.UTF_8);
        err = e.toString(StandardCharsets.UTF_8);
        return code;
    }

    static String link(String path, String name) {
        return "vless://" + ID + "@192.0.2.1:443?security=tls&sni=a.test&type=ws&path=" + path + "#" + name;
    }

    @Test
    void usageErrors() {
        for (String[] args : new String[][] {{"nope"}, {"list", "--nope"}, {"list", "word"}, {"add"}, {"use"}, {"use", "a", "b"},
                {"mode", "fast"}, {"sub"}, {"sub", "nope"}, {"list", "--profile"}, {"test", "x", "--all"}}) {
            assertEquals(2, run(args), String.join(" ", args));
            assertTrue(err.startsWith("chiddify: ") && err.contains("--help"), err);
            assertEquals("", out);
        }
    }

    @Test
    void helpAndVersion() {
        assertEquals(0, run());
        assertEquals(0, run("list", "--help"));
        assertTrue(out.contains("exit code 3"));
        assertTrue(out.lines().allMatch(l -> l.length() <= 100));
        assertEquals(0, run("--version"));
        assertTrue(out.matches("chiddify \\d+\\.\\d+\\.\\d+ with hiddify-core \\d+\\.\\d+\\.\\d+\\n"), out);
    }

    @Test
    void addListAndChoose() {
        input = link("a", "Frankfurt%201") + "\n" + link("b", "Frankfurt%202") + "\nfoo://x\n" + link("c", "Paris");
        assertEquals(0, run("add", "-"));
        assertEquals("Added 3 servers to \"My servers\".\n", out);
        assertTrue(err.contains("line 3: foo: not understood by the core"), err);
        assertEquals(0, run("add", link("c", "Paris")));
        assertTrue(err.contains("1 already there"));

        assertEquals(0, run("use", "paris"));
        assertEquals(1, run("use", "frank"));
        assertTrue(err.contains("fits 2 servers") && err.contains("Frankfurt 1") && err.contains("Frankfurt 2"), err);
        assertEquals(1, run("use", "Rome"));

        assertEquals(0, run("list"));
        assertEquals(3, out.lines().count());
        assertTrue(out.lines().filter(l -> l.startsWith("*")).allMatch(l -> l.contains("Paris")));
        assertEquals(0, run("list", "--json"));
        List<Object> all = Json.asList(Json.parse(out));
        assertEquals(3, all.size());
        assertEquals(true, Json.asMap(all.get(2)).get("selected"));
        assertFalse(out.contains(ID));
    }

    @Test
    void filesAndProfiles() throws Exception {
        Path file = home.resolve("my list.txt");
        Files.writeString(file, link("a", "One"));
        assertEquals(0, run("add", file.toString(), "--name", "Renamed", "--json"));
        assertEquals(1L, Json.parseObject(out).get("added"));
        assertEquals(1, run("add", home.resolve("missing.txt").toString()));
        assertTrue(err.contains("there is no file"));
        assertEquals(0, run("sub", "disable", "my servers"));
        assertEquals(0, run("list"));
        assertEquals("", out);
        assertEquals(0, run("list", "--profile", "My servers"));
        assertTrue(out.contains("Renamed"));
        assertEquals(1, run("sub", "update", "My servers"));
        assertEquals(0, run("sub", "remove", "My servers"));
        assertEquals(0, run("sub", "list", "--json"));
        assertEquals(List.of(), Json.parse(out));
    }

    @Test
    void nothingUsable() {
        assertEquals(1, run("add", "vless://bad"));
        assertTrue(err.contains("nothing was added") && err.contains("the user ID is missing"));
        assertEquals(0, run("list"));
        assertEquals("", out);
    }

    @Test
    void hostileNames() {
        terminal = true;
        input = link("a", "%1b%5d0%3bowned%07%0aFake%20line%e2%80%ae");
        assertEquals(0, run("add", "-"));
        assertEquals(0, run("list"));
        assertEquals(1, out.lines().count());
        assertFalse(out.contains("\u001b") || out.contains("\u0007") || out.contains("\u202e"), Json.write(out));
    }

    @Test
    void coloursOnlyInATerminal() {
        run("doctor");
        assertFalse(out.contains("\u001b"));
        terminal = true;
        run("doctor");
        assertTrue(out.contains("\u001b[32m"));
        env.put("NO_COLOR", "1");
        run("doctor");
        assertFalse(out.contains("\u001b"));
    }

    @Test
    void notConnected() {
        if (run("status") == 1) {
            return; // No systemd session here; the message about it is tested by hand.
        }
        assertEquals(3, run("status"));
        assertEquals(3, run("status", "--json"));
        assertEquals(false, Json.parseObject(out).get("connected"));
        assertEquals(3, run("env"));
        assertEquals("", out);
        assertEquals(1, run("up"));
        assertTrue(err.contains("no servers yet"), err);
        assertEquals(0, run("down"));
    }

    @Test
    void widths() {
        assertEquals(5, Text.width("🇩🇪 de"));
        assertEquals(4, Text.width("日本"));
        assertEquals(2, Text.width("👩‍💻"));
        for (String s : List.of("🇩🇪🇫🇷🇩🇪", "日本日本", "abcdefgh", "é")) {
            for (int w = 1; w < 9; w++) {
                assertEquals(w, Text.width(Text.fit(s, w)), s + " in " + w);
            }
        }
        assertEquals("1.0 kB", Units.bytes(1000));
        assertEquals("1.0 MB", Units.bytes(999_999));
    }

    @Test
    void providersCannotTakeTheNameOfAnotherProfile() throws Exception {
        assertEquals(0, run("add", link("a", "Mine")));
        var http = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0), 0);
        http.createContext("/", exchange -> {
            exchange.getResponseHeaders().add("profile-title", exchange.getRequestURI().getPath().substring(1));
            byte[] body = (link("a", "1") + "\n" + link("b", "2") + "\n" + link("c", "3")).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        http.start();
        try {
            String base = "http://127.0.0.1:" + http.getAddress().getPort() + "/";
            for (String title : List.of("local", "Main", "main", "My%20Servers")) {
                assertEquals(0, run("add", base + title), err);
            }
            assertEquals(0, run("sub", "list", "--json"));
            List<Object> names = Json.asList(Json.parse(out)).stream().map(p -> Json.asMap(p).get("name")).toList();
            assertEquals(5, names.stream().map(n -> n.toString().toLowerCase()).distinct().count(), names.toString());
            assertEquals(0, run("sub", "remove", "main (2)"));
            assertEquals(0, run("sub", "remove", "local (2)"));
            assertEquals(0, run("list", "--profile", "My servers"));
            assertTrue(out.contains("Mine"));
        } finally {
            http.stop(0);
        }
    }

    @Test
    void onlyTheTestedCoreIsFine() throws Exception {
        run("doctor", "--json");
        assertEquals(true, Json.asMap(Json.asList(Json.parse(out)).getFirst()).get("ok"), out);

        Path other = home.resolve("bin/hiddify-core");
        Files.createDirectories(other.getParent());
        Files.writeString(other, "#!/bin/sh\n");
        other.toFile().setExecutable(true);
        env.put("CHIDDIFY_CORE", other.toString());
        assertEquals(1, run("doctor", "--json"));
        assertTrue(out.contains("is not the hiddify-core"), out);

        // One that happens to be on the path is never used.
        env.remove("CHIDDIFY_CORE");
        env.put("PATH", other.getParent().toString());
        if (Files.notExists(Path.of("/usr/lib/chiddify/hiddify-core"))) {
            assertEquals(1, run("add", link("a", "x")));
            assertTrue(err.contains("reinstall chiddify"), err);
        }
    }
}
