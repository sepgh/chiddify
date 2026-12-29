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
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** With small scripts in place of the desktop's programs: each setting is a file. */
class SystemProxyTest {
    @TempDir Path home;
    Path tools;
    Path gnome;
    Path kde;
    SystemProxy proxy;

    @BeforeEach
    void setUp() throws IOException {
        tools = Files.createDirectory(home.resolve("bin"));
        gnome = Files.createDirectory(home.resolve("gnome"));
        kde = Files.createDirectory(home.resolve("kde"));
        Map<String, String> env = Map.of("HOME", home.toString(), "PATH", tools.toString());
        proxy = new SystemProxy(env, Paths.of(env));
    }

    void tool(String name, String script) throws IOException {
        Path file = tools.resolve(name);
        Files.writeString(file, "#!/bin/sh\nPATH=/usr/bin:/bin\n" + script);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwx------"));
    }

    void gnome() throws IOException {
        tool("gsettings", "f=\"" + gnome + "/$2 $3\"\n[ \"$1\" = get ] && exec cat \"$f\"\nprintf '%s\\n' \"$4\" >\"$f\"\n");
        String name = "org.gnome.system.proxy";
        for (String kind : new String[] {"http", "https", "socks"}) {
            Files.writeString(gnome.resolve(name + "." + kind + " host"), "''\n");
            Files.writeString(gnome.resolve(name + "." + kind + " port"), "0\n");
        }
        Files.writeString(gnome.resolve(name + ".http use-authentication"), "false\n");
        Files.writeString(gnome.resolve(name + " ignore-hosts"), "['localhost', '127.0.0.0/8', '::1']\n");
        Files.writeString(gnome.resolve(name + " mode"), "'none'\n");
    }

    void kde() throws IOException {
        // The arguments: --file F --group G --key K [VALUE | --delete ""]
        tool("kreadconfig6", "cat \"" + kde + "/$6\" 2>/dev/null; echo\n");
        tool("kwriteconfig6", "[ \"$7\" = --delete ] && exec rm -f \"" + kde + "/$6\"\nprintf %s \"$7\" >\"" + kde + "/$6\"\n");
    }

    static Map<String, String> all(Path directory) throws IOException {
        Map<String, String> all = new TreeMap<>();
        try (Stream<Path> files = Files.list(directory)) {
            for (Path file : files.toList()) {
                all.put(file.getFileName().toString(), Files.readString(file).strip());
            }
        }
        return all;
    }

    String mode() throws IOException {
        return all(gnome).get("org.gnome.system.proxy mode");
    }

    @Test
    void bothDesktopsAndBack() throws IOException {
        gnome();
        kde();
        Files.writeString(kde.resolve("httpProxy"), "http://old.test 8080");
        Files.writeString(kde.resolve("ProxyType"), "4");
        Map<String, String> gnomeBefore = all(gnome);
        Map<String, String> kdeBefore = all(kde);

        proxy.on(2080, true);
        assertTrue(proxy.set() && proxy.uses(2080));
        assertFalse(proxy.uses(2081));
        assertEquals("'manual'", mode());
        assertEquals("2080", all(gnome).get("org.gnome.system.proxy.socks port"));
        assertTrue(all(gnome).get("org.gnome.system.proxy ignore-hosts").contains("'192.168.0.0/16'"));
        assertEquals("socks://127.0.0.1 2080", all(kde).get("socksProxy"));
        assertEquals("1", all(kde).get("ProxyType"));

        // Another port, and the same one again: the first values are still the ones to go back to.
        proxy.on(2090, false);
        proxy.on(2090, false);
        assertTrue(proxy.uses(2090));
        assertFalse(all(gnome).get("org.gnome.system.proxy ignore-hosts").contains("192.168"));

        proxy.off();
        assertEquals(gnomeBefore, all(gnome));
        assertEquals(kdeBefore, all(kde));
        assertFalse(proxy.set());
        proxy.off();
        assertEquals(gnomeBefore, all(gnome));
    }

    @Test
    void somebodyElsesChangeStays() throws IOException {
        gnome();
        proxy.on(2080, true);
        Files.writeString(gnome.resolve("org.gnome.system.proxy.http port"), "9999");
        assertFalse(proxy.uses(2080));
        proxy.off();
        assertEquals("'manual'", mode());
        assertEquals("9999", all(gnome).get("org.gnome.system.proxy.http port"));
        assertFalse(proxy.set());

        // It is also what comes back after chiddify's turn.
        proxy.on(2080, true);
        proxy.off();
        assertEquals("9999", all(gnome).get("org.gnome.system.proxy.http port"));
    }

    @Test
    void aLostFileDoesNotLeaveADeadProxy() throws IOException {
        gnome();
        proxy.on(2080, true);
        Files.delete(home.resolve(".local/state/chiddify/system-proxy.json"));
        proxy.on(2080, true);
        proxy.off();
        assertEquals("'none'", mode());
    }

    @Test
    void withoutADesktop() throws IOException {
        assertFalse(proxy.available());
        assertTrue(assertThrows(Failure.class, () -> proxy.on(2080, true)).getMessage().contains("chiddify env"));
        assertFalse(proxy.set());

        // It answers and does not keep anything, as without a session.
        gnome();
        tool("gsettings", "[ \"$1\" = get ] && exec cat \"" + gnome + "/$2 $3\"\n");
        assertTrue(proxy.available());
        assertThrows(Failure.class, () -> proxy.on(2080, true));
        assertFalse(proxy.set());
    }
}
