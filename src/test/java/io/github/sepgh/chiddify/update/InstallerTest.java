package io.github.sepgh.chiddify.update;

import static io.github.sepgh.chiddify.update.ReleaseSiteTest.message;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.sepgh.chiddify.json.Json;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.Parameter;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.provider.EnumSource;

@ParameterizedClass
@EnumSource(PackageKind.class)
class InstallerTest {
    @Parameter PackageKind kind;
    @TempDir Path work;
    Path from;
    Path store;
    TestReleases releases;
    final List<String> installed = new ArrayList<>();
    boolean works = true;

    @BeforeEach
    void setUp() throws IOException {
        releases = new TestReleases();
        from = Files.createDirectory(work.resolve("from"));
        store = work.resolve("store");
    }

    @AfterEach
    void tearDown() {
        releases.close();
    }

    Installer installer(String current) {
        return new Installer(store, current, releases.keys, kind, (file, version, older) -> {
            try {
                assertTrue(file.startsWith(store), "apt must only see the checked copy");
                assertArrayEquals(TestReleases.content(version), Files.readAllBytes(file));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            installed.add(version + (older ? " older" : ""));
            return works;
        });
    }

    void offer(String version) throws IOException {
        Release release = releases.release(version, kind);
        Files.write(from.resolve(release.packageName()), TestReleases.content(version));
        Installer.describe(release, from);
    }

    List<String> kept() throws IOException {
        try (Stream<Path> files = Files.list(store)) {
            return files.map(f -> f.getFileName().toString()).filter(n -> !n.equals(".lock")).sorted().toList();
        }
    }

    @Test
    void updateAndRollback() throws IOException {
        offer("1.0.0");
        offer("1.1.0");
        installer("1.0.0").install(from, "1.1.0");
        assertEquals(List.of("1.0.0", "1.1.0"), kept());
        offer("1.10.0");
        installer("1.1.0").install(from, "1.10.0");
        assertEquals(List.of("1.1.0", "1.10.0"), kept());
        assertEquals(Optional.of("1.1.0"), installer("1.10.0").previous());
        installer("1.10.0").rollback();
        assertEquals(List.of("1.1.0", "1.10.0", "1.1.0 older"), installed);
        assertEquals(List.of("1.1.0"), kept());
        assertEquals("no earlier version is kept here", message(() -> installer("1.1.0").rollback()));
    }

    /** The key was replaced since the kept package came, and a killed update left a version that never ran. */
    @Test
    void rollbackSurvivesNewKeysAndKilledUpdates() throws IOException {
        offer("1.0.0");
        offer("1.1.0");
        Installer killed = new Installer(store, "1.0.0", releases.keys, kind, (file, version, older) -> {
            throw new IllegalStateException("killed");
        });
        assertThrows(IllegalStateException.class, () -> killed.install(from, "1.1.0"));
        assertEquals(List.of("1.0.0", "1.1.0"), kept());
        offer("1.2.0");
        installer("1.0.0").install(from, "1.2.0");
        assertEquals(List.of("1.0.0", "1.2.0"), kept());
        new Installer(store, "1.2.0", List.of(TestReleases.text(TestReleases.pair())), kind, (file, version, older) -> older)
                .rollback();
        assertEquals(List.of("1.0.0"), kept());
    }

    @Test
    void aDamagedKeptPackageIsReplacedOrRefused() throws IOException {
        offer("1.0.0");
        offer("1.1.0");
        installer("1.0.0").install(from, "1.1.0");
        Files.write(store.resolve("1.1.0").resolve(kind.file("1.1.0")), new byte[0]);
        assertFalse(installer("1.1.0").keepsCurrent());
        offer("1.2.0");
        installer("1.1.0").install(from, "1.2.0");
        assertTrue(installer("1.1.0").keepsCurrent());
        Files.write(store.resolve("1.1.0").resolve(kind.file("1.1.0")), new byte[0]);
        assertTrue(message(() -> installer("1.2.0").rollback()).contains("damaged"));
        assertEquals(List.of("1.1.0", "1.2.0"), installed);
    }

    @Test
    void neverGoesBack() throws IOException {
        offer("1.0.0");
        for (String version : List.of("1.0.0", "0.9.0", "../../etc", "")) {
            assertTrue(message(() -> installer("1.0.0").install(from, version)).contains("never goes back"));
        }
        // An older release under a newer name.
        Files.move(from.resolve("1.0.0.json"), from.resolve("2.0.0.json"));
        Files.move(from.resolve("1.0.0.sig"), from.resolve("2.0.0.sig"));
        assertEquals("this is version 1.0.0, not 2.0.0", message(() -> installer("1.5.0").install(from, "2.0.0")));
        assertEquals(List.of(), installed);
        assertEquals(List.of(), kept());
    }

    @Test
    void checksEverythingAgain() throws IOException {
        offer("1.1.0");
        Path file = from.resolve(kind.file("1.1.0"));
        byte[] changed = Files.readAllBytes(file);
        changed[7] ^= 1;
        Files.write(file, changed);
        assertTrue(message(() -> installer("1.0.0").install(from, "1.1.0")).contains("not the one that was signed"));
        offer("1.1.0");
        Files.write(from.resolve("1.1.0.sig"), new byte[64]);
        assertTrue(message(() -> installer("1.0.0").install(from, "1.1.0")).contains("not signed by"));
        assertEquals(List.of(), installed);
        assertEquals(List.of(), kept());
    }

    @Test
    void aFailedInstallationIsNotKept() throws IOException {
        offer("1.0.0");
        offer("1.1.0");
        works = false;
        assertTrue(message(() -> installer("1.0.0").install(from, "1.1.0")).contains("was not installed"));
        assertEquals(List.of("1.0.0"), kept());
        assertTrue(installer("1.0.0").keepsCurrent());
        assertFalse(installer("1.1.0").keepsCurrent());
        works = true;
        installer("1.0.0").install(from, "1.1.0");
        works = false;
        assertTrue(message(() -> installer("1.1.0").rollback()).contains("was not installed"));
        assertEquals(List.of("1.0.0", "1.1.0"), kept());
    }

    /** A release from before there was a package for Fedora. */
    @Test
    void aReleaseWithoutThisKindOfPackage() {
        Map<String, Object> fields = new LinkedHashMap<>(TestReleases.fields("1.1.0"));
        fields.remove("rpm");
        byte[] json = Json.write(fields).getBytes(StandardCharsets.UTF_8);
        byte[] signature = TestReleases.sign(releases.pair, json);
        if (kind == PackageKind.DEB) {
            assertEquals("1.1.0", Release.verified(json, signature, releases.keys, kind).version());
        } else {
            assertEquals("the release has no package for this system",
                    message(() -> Release.verified(json, signature, releases.keys, kind)));
        }
    }
}
