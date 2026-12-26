package io.github.sepgh.chiddify.sub;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.RealCore;
import io.github.sepgh.chiddify.importer.CoreParser;
import io.github.sepgh.chiddify.importer.Importer;
import io.github.sepgh.chiddify.model.Profile;
import io.github.sepgh.chiddify.model.Server;
import io.github.sepgh.chiddify.model.State;
import io.github.sepgh.chiddify.model.Usage;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UpdaterTest {
    @TempDir Path work;
    HttpServer http;
    String base;
    final List<String> agents = new ArrayList<>();
    /** What the provider answers, by a word in the user agent; "" is for everyone else. */
    Map<String, String> answers = Map.of();
    Map<String, String> headers = Map.of();
    int status = 200;
    Updater updater;

    @BeforeEach
    void setUp() throws IOException {
        updater = new Updater(new Fetcher(), new Importer(new CoreParser(RealCore.path(), work)));
        http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        base = "http://127.0.0.1:" + http.getAddress().getPort();
        http.createContext("/sub", exchange -> {
            String agent = exchange.getRequestHeaders().getFirst("User-Agent");
            agents.add(agent);
            headers.forEach((k, v) -> exchange.getResponseHeaders().add(k,
                    new String(v.getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1)));
            byte[] body = answers.entrySet().stream().filter(e -> !e.getKey().isEmpty() && agent.contains(e.getKey()))
                    .map(Map.Entry::getValue).findFirst().orElse(answers.getOrDefault("", "")).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        http.createContext("/file", exchange -> {
            exchange.getResponseHeaders().add("Location", "file:///etc/passwd");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        http.createContext("/loop", exchange -> {
            exchange.getResponseHeaders().add("Location", "/loop");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        http.createContext("/moved", exchange -> {
            exchange.getResponseHeaders().add("Location", "/sub");
            exchange.sendResponseHeaders(301, -1);
            exchange.close();
        });
        http.start();
    }

    @AfterEach
    void tearDown() {
        http.stop(0);
    }

    static String link(int n, String path, String name) {
        return "vless://11111111-2222-3333-4444-55555555555" + n + "@192.0.2." + n + ":443?security=tls&sni=a.test&type=ws&path="
                + path + "#" + name;
    }

    static String links(int count) {
        StringBuilder text = new StringBuilder();
        for (int i = 1; i <= count; i++) {
            text.append(link(i, "a", "n" + i)).append('\n');
        }
        return text.toString();
    }

    Profile create(String path) {
        return updater.create("p", base + path, null, null, null);
    }

    @Test
    void readsHeaders() {
        answers = Map.of("", Base64.getEncoder().encodeToString(links(3).getBytes()));
        headers = Map.of("Profile-Title", "base64:" + Base64.getEncoder().encodeToString("Mein Abo 🚀".getBytes()),
                "Subscription-Userinfo", "upload=10; download=20.5; total=100; expire=1900000000",
                "Profile-Update-Interval", "6", "Support-Url", "javascript:alert(1)", "Profile-Web-Page-Url", "https://a.test/x");
        Profile p = create("/moved");
        assertEquals("Mein Abo 🚀", p.name());
        assertEquals(new Usage(10, 20, 100, 1900000000), p.usage());
        assertEquals(6, p.intervalHours());
        assertNull(p.supportUrl());
        assertEquals("https://a.test/x", p.webPage());
        assertEquals(3, p.servers().size());
        assertEquals(List.of(Updater.USER_AGENT), agents);
    }

    @Test
    void readsLinesInTheBodyAndIgnoresNonsense() {
        answers = Map.of("", "#profile-title: Körper\n#subscription-userinfo: upload=x; total=; nonsense\n"
                + "#profile-update-interval: 99999\n#support-url: https://t.test/me\n" + links(3));
        Profile p = create("/sub");
        assertEquals("Körper", p.name());
        assertNull(p.usage());
        assertEquals(12, p.intervalHours());
        assertEquals("https://t.test/me", p.supportUrl());
    }

    @Test
    void asksAsOtherAppsWhenItGetsLittle() {
        answers = Map.of("", links(1), "mihomo", """
                proxies:
                  - {name: a, type: trojan, server: 192.0.2.1, port: 443, password: p}
                  - {name: b, type: trojan, server: 192.0.2.2, port: 443, password: p}
                  - {name: c, type: trojan, server: 192.0.2.3, port: 443, password: p}
                """);
        assertEquals(3, create("/sub").servers().size());
        assertEquals(3, agents.size());
    }

    @Test
    void neverReplacesTheUsersOwnUserAgent() {
        answers = Map.of("", links(1));
        assertEquals(1, updater.create("p", base + "/sub", "Mine", "special/1", null).servers().size());
        assertEquals(List.of("special/1"), agents);
    }

    @Test
    void aFailedUpdateKeepsTheServers() {
        answers = Map.of("", links(3));
        Profile good = create("/sub");
        for (String body : List.of("", "<!DOCTYPE html><html>login</html>", "vless://x@0.0.0.0:1#Expired", "nonsense")) {
            answers = Map.of("", body);
            Profile after = updater.update(good, null);
            assertEquals(good.servers(), after.servers(), body);
            assertFalse(after.problem().isBlank());
            assertFalse(after.problem().contains(base));
        }
        status = 403;
        answers = Map.of("", links(3));
        assertEquals("the provider answered with error 403", updater.update(good, null).problem());
        http.stop(0);
        assertEquals("cannot reach the provider", updater.update(good, null).problem());
    }

    @Test
    void fallsBackWhenTheProxyIsBroken() {
        answers = Map.of("", links(3));
        assertEquals(3, updater.create("p", base + "/sub", null, null,
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 1)).servers().size());
    }

    @Test
    void refusesOddRedirects() {
        assertThrows(Failure.class, () -> create("/file"));
        assertThrows(Failure.class, () -> create("/loop"));
    }

    @Test
    void selectionAndFavouritesFollowTheirServers() {
        answers = Map.of("", links(3));
        Profile first = create("/sub");
        State state = State.empty().withProfile(first);
        String chosen = first.servers().get(1).id();
        List<Server> starred = new ArrayList<>(first.servers());
        starred.set(2, starred.get(2).withFavourite(true));
        state = state.withProfile(first.withServers(starred)).withSelected(chosen);

        // The path of 2 changed and it was renamed; 3 moved to a new address under its old name.
        answers = Map.of("", link(1, "a", "n1") + "\n" + link(2, "b", "renamed") + "\n" + link(4, "a", "n3"));
        Profile second = updater.update(state.profiles().getFirst(), null);
        assertNull(second.problem());
        State merged = Updater.merge(state, second);
        assertNotEquals(chosen, merged.selected());
        assertEquals("renamed", merged.server(merged.selected()).orElseThrow().name());
        assertEquals(List.of("n3"), merged.active().stream().filter(Server::favourite).map(Server::name).toList());

        answers = Map.of("", link(1, "a", "n1"));
        State gone = Updater.merge(merged, updater.update(second, null));
        assertEquals(State.AUTO, gone.selected());
        assertTrue(gone.active().stream().noneMatch(Server::favourite));
    }

    @Test
    void changesDuringADownloadStay() {
        answers = Map.of("", links(3));
        Profile old = create("/sub");
        State state = State.empty().withProfile(old);
        Profile good = updater.update(old, null);
        assertFalse(Updater.merge(state.withProfile(old.withEnabled(false)), good).profiles().getFirst().enabled());

        answers = Map.of("", "");
        Profile failed = updater.update(old.withServers(List.of()), null);
        Profile after = Updater.merge(state, failed).profiles().getFirst();
        assertEquals(3, after.servers().size());
        assertFalse(after.problem().isEmpty());
    }

    @Test
    void aProviderThatStopsSendingIsGivenUp() {
        http.createContext("/stall", exchange -> {
            exchange.sendResponseHeaders(200, 1000);
            exchange.getResponseBody().write("vless://".getBytes());
            exchange.getResponseBody().flush();
        });
        Fetcher quick = new Fetcher(java.time.Duration.ofMillis(300));
        IOException e = org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(5),
                () -> assertThrows(IOException.class, () -> quick.fetch(base + "/stall", "x", null)));
        assertEquals("the provider did not send everything in time", e.getMessage());
    }
}
