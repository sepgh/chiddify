package io.github.sepgh.chiddify.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import io.github.sepgh.chiddify.RealCore;
import io.github.sepgh.chiddify.app.Actions;
import io.github.sepgh.chiddify.core.CoreApi;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.model.Profile;
import io.github.sepgh.chiddify.model.Rejected;
import io.github.sepgh.chiddify.model.Server;
import io.github.sepgh.chiddify.model.State;
import io.github.sepgh.chiddify.model.Usage;
import io.github.sepgh.chiddify.store.Paths;
import io.github.sepgh.chiddify.store.StateStore;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AppTest {
    @TempDir Path home;
    Map<String, String> env;
    StateStore store;
    App app;

    @BeforeEach
    void setUp() {
        env = Map.of("HOME", home.toString(), "CHIDDIFY_CORE", RealCore.path().toString(), "CHIDDIFY_UNIT",
                "chiddify-test-none");
        store = new StateStore(Paths.of(env));
        open();
    }

    /** Work runs at once, so a test sees its result after the key. */
    void open() {
        App.Jobs jobs = new App.Jobs() {
            @Override
            public Runnable start(Runnable work) {
                work.run();
                return () -> { };
            }

            @Override
            public void post(Runnable change) {
                change.run();
            }
        };
        app = new App(new Actions(env), Look.of(true), jobs, () -> { });
        app.connection(java.util.Optional.empty());
    }

    static Server server(String id, String name) {
        return new Server(id, name, false, Json.object("type", "vless", "server", "192.0.2.1", "server_port", 443L,
                "tls", Json.object("enabled", true), "transport", Json.object("type", "ws")), null, false, false);
    }

    static Profile profile(String id, String name, List<Server> servers) {
        long now = Instant.now().getEpochSecond();
        return new Profile(id, name, "https://example.test/" + id, null, 12, true, servers,
                List.of(new Rejected("line 3", "ssh: refused")), new Usage(1L << 30, 3L << 30, 10L << 30, now + 5 * 86_400 + 60),
                null, null, now - 7200, now - 7200, null);
    }

    void demo() {
        store.update(s -> s.withProfile(profile("p1", "Work", List.of(server("s1", "Frankfurt"), server("s2", "Paris"),
                server("s3", "Oslo")))).withProfile(profile("p2", "Home", List.of(server("s4", "東京 🇯🇵 Tokyo")))));
        app.reload();
    }

    String draw(int width, int height) {
        Buffer buffer = Buffer.empty(new Rect(0, 0, width, height));
        app.render(buffer);
        return buffer.toAnsiStringTrimmed().replaceAll("\u001b\\[[0-9;:]*m", "");
    }

    void keys(String... keys) {
        for (String key : keys) {
            app.key(key);
        }
    }

    @Test
    void firstRunSaysWhatToDo() {
        String screen = draw(80, 24);
        assertTrue(screen.contains("Paste a link"), screen);
        assertTrue(screen.contains("○ Not connected"), screen);
        keys("Space");
        assertTrue(draw(80, 24).contains("no server yet"));
    }

    @Test
    void homeShowsTheProfile() {
        demo();
        store.update(s -> s.withSelected("s2"));
        app.reload();
        String screen = draw(100, 30);
        for (String part : List.of("Paris", "Work", "4.3 GB / 10.7 GB", "in 5 days", "Down", "Up")) {
            assertTrue(screen.contains(part), part + "\n" + screen);
        }
    }

    @Test
    void everyScreenFitsEverySize() {
        demo();
        app.sample(new CoreApi.Speed(123_456_789, 987_654_321));
        for (int[] size : new int[][] {{60, 15}, {80, 24}, {200, 60}, {59, 24}, {80, 14}, {10, 3}, {1, 1}}) {
            for (String screen : List.of("1", "2", "3")) {
                for (String box : List.of("Esc", ":", "?", "a")) {
                    app.close();
                    keys(screen, box);
                    List<String> lines = draw(size[0], size[1]).lines().toList();
                    assertTrue(lines.size() <= size[1]);
                    if (size[0] >= App.LEAST_WIDTH && size[1] >= App.LEAST_HEIGHT) {
                        assertTrue(lines.getFirst().startsWith("╭") && lines.getLast().startsWith("╰"), lines.toString());
                    }
                }
            }
        }
        app.close();
        assertTrue(draw(50, 10).contains("needs 60x15"));
    }

    @Test
    void searchFindsAndEnterChooses() {
        demo();
        keys("2", "/", "p", "a", "r");
        String screen = draw(80, 24);
        assertTrue(screen.contains("Paris") && !screen.contains("Oslo"), screen);
        // Letters are text while searching: q does not quit.
        keys("q");
        assertFalse(app.ended());
        assertTrue(draw(80, 24).contains("No server fits"));
        keys("Backspace", "Enter", "f");
        assertTrue(store.read().server("s2").orElseThrow().favourite());
        keys("Esc");
        screen = draw(80, 24);
        assertTrue(screen.indexOf("Paris") < screen.indexOf("Frankfurt"), "a star keeps it on top\n" + screen);
    }

    @Test
    void theCursorStaysOnItsServer() {
        demo();
        keys("2", "Down", "Down", "Down");
        assertTrue(draw(80, 24).lines().anyMatch(l -> l.contains("▌") && l.contains("Oslo")));
        keys("s");
        assertTrue(draw(80, 24).lines().anyMatch(l -> l.contains("▌") && l.contains("Oslo")));
    }

    @Test
    void wideNamesKeepTheColumns() {
        demo();
        keys("2");
        List<Integer> columns = new ArrayList<>();
        for (String line : draw(80, 24).lines().filter(l -> l.contains("vless")).toList()) {
            columns.add(dev.tamboui.text.CharWidth.of(line.substring(0, line.indexOf("vless"))));
        }
        assertEquals(4, columns.size());
        assertEquals(1, columns.stream().distinct().count(), columns.toString());
    }

    @Test
    void profilesCanBeChanged() {
        demo();
        keys("3", "Space");
        assertFalse(store.read().profiles().getFirst().enabled());
        keys("Space", "J");
        assertEquals("Home", store.read().profiles().getFirst().name());
        // The cursor went with the profile that moved.
        keys("r", "Ctrl+u", "N", "e", "w", "Enter");
        assertEquals("New", store.read().profiles().get(1).name());
        keys("d", "n");
        assertEquals(2, store.read().profiles().size());
        keys("d", "y");
        assertEquals(List.of("Home"), store.read().profiles().stream().map(Profile::name).toList());
        keys("Enter");
        assertTrue(draw(80, 24).contains("line 3: ssh: refused"));
    }

    @Test
    void aPastedLinkIsShownAndThenAdded() {
        app.paste("vless://11111111-2222-3333-4444-555555555555@192.0.2.1:443?security=tls&sni=a.test&type=ws&path=a#Berlin\n");
        assertTrue(store.read().profiles().isEmpty(), "nothing is imported before Enter");
        assertTrue(draw(80, 24).contains("#Berlin"));
        keys("Enter");
        assertEquals("Berlin", store.read().profiles().getFirst().servers().getFirst().name());
        assertTrue(draw(80, 24).contains("Added 1 server to My servers"));
        app.paste("nothing useful");
        keys("Enter");
        assertTrue(draw(80, 24).contains("✕"));
    }

    @Test
    void thePaletteRunsActionsOfOtherScreens() {
        demo();
        keys(":");
        app.paste("sort");
        keys("Enter");
        assertTrue(draw(80, 24).contains("by name"));
        keys(":", "Esc", "?");
        assertTrue(draw(80, 40).contains("Next screen"));
    }

    @Test
    void theMouseWorks() {
        demo();
        String top = draw(80, 24).lines().findFirst().orElseThrow();
        app.click(top.indexOf("3 Profiles"), 0);
        String screen = draw(80, 24);
        assertTrue(screen.contains("update all"), screen);
        app.scroll(3);
        assertTrue(draw(80, 24).lines().anyMatch(l -> l.contains("▌") && l.contains("Home")));
    }

    @Test
    void thousandsOfServersStayFast() {
        store.update(s -> s.withProfile(profile("p1", "Big", IntStream.range(0, 5000)
                .mapToObj(i -> server("s" + i, "Server " + i)).toList())));
        app.reload();
        keys("2", "End");
        assertTrue(draw(80, 24).contains("Server 4999"));
        long start = System.nanoTime();
        for (int i = 0; i < 50; i++) {
            keys("Up");
            draw(120, 40);
        }
        long each = (System.nanoTime() - start) / 50_000_000;
        assertTrue(each < 50, each + " ms for each key");
    }

    @Test
    void noColourStillShowsTheCursor() {
        demo();
        app = new App(new Actions(env), Look.of(false), new App.Jobs() {
            @Override
            public Runnable start(Runnable work) {
                return () -> { };
            }

            @Override
            public void post(Runnable change) {}
        }, () -> { });
        keys("2");
        Buffer buffer = Buffer.empty(new Rect(0, 0, 80, 24));
        app.render(buffer);
        String raw = buffer.toAnsiStringTrimmed();
        assertFalse(raw.matches("(?s).*\u001b\\[[0-9;]*(3|4|9)[0-7][;m].*") || raw.contains("38;5") || raw.contains("48;5"));
        assertTrue(raw.contains("▌"));
    }

    @Test
    void quitting() {
        keys("q");
        assertTrue(app.ended());
        open();
        keys("a", "q");
        assertFalse(app.ended(), "q is text in a box that asks for a link");
        keys("Ctrl+c");
        assertTrue(app.ended());
    }
}
