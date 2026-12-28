package io.github.sepgh.chiddify.update;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.Version;
import io.github.sepgh.chiddify.json.Json;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReleaseSiteTest {
    @TempDir Path work;
    TestReleases releases;
    ReleaseSite site;

    @BeforeEach
    void setUp() throws IOException {
        releases = new TestReleases();
        site = new ReleaseSite(releases.url, releases.keys, null);
    }

    @AfterEach
    void tearDown() {
        releases.close();
    }

    static String message(org.junit.jupiter.api.function.Executable what) {
        return assertThrows(Failure.class, what).getMessage();
    }

    @Test
    void findsAndDownloads() throws IOException {
        assertEquals(Optional.empty(), site.newest());
        releases.publish("1.2.3");
        Release release = site.newest().orElseThrow();
        assertEquals("1.2.3", release.version());
        long[] seen = {0};
        Path file = site.download(release, work, n -> seen[0] = n);
        assertArrayEquals(TestReleases.content("1.2.3"), Files.readAllBytes(file));
        assertEquals(release.size(), seen[0]);
        // The right file is not downloaded twice, and a damaged one is replaced.
        releases.files.remove("/download/v1.2.3/" + release.packageName());
        assertEquals(file, site.download(release, work, n -> { }));
        Files.write(file, new byte[(int) release.size()]);
        assertEquals("the release has no package", message(() -> site.download(release, work, n -> { })));
        releases.publish("1.2.3");
        site.download(release, work, n -> { });
        assertArrayEquals(TestReleases.content("1.2.3"), Files.readAllBytes(file));
    }

    @Test
    void anUnsignedDescriptionIsNotRead() {
        releases.publish("1.2.3");
        assertEquals("1.2.3", site.version("1.2.3").orElseThrow().version());
        byte[] json = releases.files.get("/latest/download/release.json");
        byte[] signature = releases.files.get("/latest/download/release.json.sig");
        for (byte[] wrong : List.of(new byte[0], new byte[64], new byte[65], TestReleases.sign(TestReleases.pair(), json))) {
            releases.files.put("/latest/download/release.json.sig", wrong);
            assertTrue(message(site::newest).contains("not signed by"));
        }
        releases.files.put("/latest/download/release.json.sig", signature);
        json[json.length - 5] ^= 1;
        assertTrue(message(site::newest).contains("not signed by"));
        // A description without a signature is as good as none.
        releases.files.remove("/latest/download/release.json.sig");
        assertEquals(Optional.empty(), site.newest());
        // Another version's true description does not pass for this one.
        releases.files.put("/download/v9.9.9/release.json", releases.release("1.2.3").json());
        releases.files.put("/download/v9.9.9/release.json.sig", releases.release("1.2.3").signature());
        assertEquals(Optional.empty(), site.version("9.9.9"));
    }

    @Test
    void signedButUnusableDescriptions() {
        for (Map.Entry<String, Object> wrong : List.<Map.Entry<String, Object>>of(Map.entry("format", 2L),
                Map.entry("name", "other"), Map.entry("version", "../../etc"), Map.entry("version", "1.2"),
                Map.entry("sha256", "x"), Map.entry("size", 0L), Map.entry("size", 900_000_000_000L))) {
            Map<String, Object> fields = TestReleases.fields("1.2.3");
            fields.put(wrong.getKey(), wrong.getValue());
            byte[] json = Json.write(fields).getBytes(StandardCharsets.UTF_8);
            message(() -> Release.verified(json, TestReleases.sign(releases.pair, json), releases.keys, PackageKind.DEB));
        }
        byte[] text = "[]".getBytes(StandardCharsets.UTF_8);
        assertTrue(message(() -> Release.verified(text, TestReleases.sign(releases.pair, text), releases.keys, PackageKind.DEB))
                .contains("damaged"));
    }

    @Test
    void aChangedPackageIsNotKept() throws IOException {
        Release release = releases.publish("1.2.3");
        String place = "/download/v1.2.3/" + release.packageName();
        byte[] changed = TestReleases.content("1.2.3");
        changed[100] ^= 1;
        releases.files.put(place, changed);
        assertTrue(message(() -> site.download(release, work, n -> { })).contains("not the one that was signed"));
        releases.files.put(place, new byte[(int) release.size() + 1]);
        assertTrue(message(() -> site.download(release, work, n -> { })).contains("larger than it should be"));
        releases.files.put(place, new byte[10]);
        assertTrue(message(() -> site.download(release, work, n -> { })).contains("not the one that was signed"));
        try (var files = Files.list(work)) {
            assertEquals(0, files.count());
        }
    }

    @Test
    void networkProblems() throws IOException {
        Release release = releases.publish("1.2.3");
        releases.http.createContext("/r/latest/download/release.json", exchange -> {
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        assertTrue(message(site::newest).contains("error 500"));
        releases.http.createContext("/r/download/v1.2.3/" + release.packageName(), exchange -> {
            exchange.sendResponseHeaders(200, release.size());
            exchange.getResponseBody().write(new byte[1000]);
            exchange.getResponseBody().flush();
        });
        ReleaseSite hasty = new ReleaseSite(releases.url, releases.keys, null, Duration.ofMillis(300),
                PackageKind.here());
        assertTrue(message(() -> hasty.download(release, work, n -> { })).contains("stopped answering"));
        releases.http.createContext("/r/download/v7.0.0/release.json", exchange -> {
            exchange.sendResponseHeaders(200, 1000);
            for (int i = 0; i < 1000; i++) {
                exchange.getResponseBody().write(' ');
                exchange.getResponseBody().flush();
                sleep(20);
            }
        });
        assertTimeoutPreemptively(Duration.ofSeconds(5),
                () -> assertTrue(message(() -> hasty.version("7.0.0")).contains("stopped answering")));
        ReleaseSite proxied = new ReleaseSite(releases.url, releases.keys, new InetSocketAddress("127.0.0.1", 1));
        assertTrue(message(proxied::newest).contains("cannot reach the site through the connection"));
    }

    @Test
    void aBrokenTransferHasAReason() throws IOException {
        Release release = releases.publish("1.2.3");
        releases.http.createContext("/r/download/v1.2.3/" + release.packageName(), exchange -> {
            exchange.sendResponseHeaders(200, release.size());
            exchange.getResponseBody().write(new byte[1000]);
            exchange.getResponseBody().flush();
            throw new IOException("the server fell over");
        });
        assertEquals("cannot download the package: the transfer broke off",
                message(() -> site.download(release, work, n -> { })));
    }

    private static void sleep(long milliseconds) {
        try {
            Thread.sleep(milliseconds);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void versionsAreNumbers() {
        assertTrue(Version.compare("0.10.0", "0.9.9") > 0);
        assertTrue(Version.compare("1.0.0", "0.99.99") > 0);
        assertEquals(0, Version.compare("1.2.3", "1.2.3"));
    }

    @Test
    void theBuiltInKeysAreKeys() {
        assertTrue(Version.UPDATE_URL.startsWith("https://github.com/"));
        assertTrue(message(() -> Release.verified(new byte[1], new byte[64], Version.UPDATE_KEYS, PackageKind.DEB)).contains("not signed by"));
    }
}
