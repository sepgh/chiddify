package io.github.sepgh.chiddify.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.Version;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.store.Paths;
import io.github.sepgh.chiddify.update.Installer;
import io.github.sepgh.chiddify.update.ReleaseSite;
import io.github.sepgh.chiddify.update.TestReleases;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Installing for real is tested with the package, in tests/e2e/update.sh. */
class UpdateCommandTest {
    @TempDir Path home;
    TestReleases releases;
    ByteArrayOutputStream text = new ByteArrayOutputStream();
    UpdateCommand command;

    @BeforeEach
    void setUp() throws IOException {
        releases = new TestReleases();
        PrintStream stream = new PrintStream(text, true, StandardCharsets.UTF_8);
        command = new UpdateCommand(Paths.of(Map.of("HOME", home.toString())), new ByteArrayInputStream(new byte[0]),
                new Out(stream, stream, false, false), () -> new ReleaseSite(releases.url, releases.keys, null),
                new Installer(), () -> false);
    }

    @AfterEach
    void tearDown() {
        releases.close();
    }

    String run(String... options) {
        text.reset();
        assertEquals(0, command.update(new Arguments("update", List.of(options),
                Set.of("--json", "--check", "--rollback", "--yes"), Set.of())));
        return text.toString(StandardCharsets.UTF_8);
    }

    @Test
    void check() {
        assertEquals("There is no signed release yet. You have " + Version.CURRENT + ".\n", run("--check"));
        releases.publish(Version.CURRENT);
        assertEquals("chiddify " + Version.CURRENT + " is the newest version.\n", run());
        assertEquals(false, Json.parseObject(run("--check", "--json")).get("update"));
        releases.publish("0.0.1");
        assertEquals("chiddify " + Version.CURRENT + " is the newest version.\n", run());
        releases.publish("999.0.0");
        String out = run("--check");
        assertTrue(out.startsWith("chiddify 999.0.0 is available, from 2027-01-02. You have " + Version.CURRENT), out);
        assertTrue(out.contains("  - One\n  - Two") && !out.contains("\u001b"), out);
        assertTrue(out.endsWith("Install it with: chiddify update\n"), out);
        Map<String, Object> json = Json.parseObject(run("--check", "--json"));
        assertEquals("999.0.0", json.get("newest"));
        assertEquals(true, json.get("update"));
    }

    @Test
    void onlyThePackageUpdatesItself() {
        releases.publish("999.0.0");
        for (String option : List.of("--yes", "--rollback")) {
            assertTrue(assertThrows(Failure.class, () -> run(option)).getMessage().contains("another copy"));
        }
        assertFalse(home.resolve(".cache").toFile().exists());
    }

    @Test
    void wrongUse() {
        for (List<String> options : List.of(List.of("--json"), List.of("--check", "--yes"), List.of("--check", "--rollback"))) {
            assertEquals(2, assertThrows(Failure.class, () -> run(options.toArray(String[]::new))).exitCode());
        }
        assertEquals(2, assertThrows(Failure.class, () -> command.asRoot(List.of("rollback"))).exitCode());
    }

    @Test
    void onlyYesIsYes() {
        Out out = new Out(new PrintStream(text), new PrintStream(text), true, false);
        for (String answer : List.of("", "\n", "n\n", "yesterday\n", "\ny\n")) {
            assertFalse(out.agrees("?", new ByteArrayInputStream(answer.getBytes(StandardCharsets.UTF_8))), answer);
        }
        for (String answer : List.of("y", "Y\n", "yes\n", " y \n")) {
            assertTrue(out.agrees("?", new ByteArrayInputStream(answer.getBytes(StandardCharsets.UTF_8))), answer);
        }
    }
}
