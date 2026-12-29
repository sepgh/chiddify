package io.github.sepgh.chiddify.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.RealCore;
import io.github.sepgh.chiddify.app.Actions;
import io.github.sepgh.chiddify.core.CoreApi;
import io.github.sepgh.chiddify.core.CoreService;
import io.github.sepgh.chiddify.importer.Input;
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
    List<String> copied = new ArrayList<>();
    List<Runnable> later = new ArrayList<>();
    /** Null for the real ones. */
    Actions actions;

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
            public void after(long milliseconds, Runnable change) {
                later.add(change);
            }

            @Override
            public void post(Runnable change) {
                change.run();
            }
        };
        app = new App(actions == null ? new Actions(env) : actions, Look.of(true), jobs, () -> { }, String::valueOf, copied::add);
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
            for (String screen : List.of("1", "2", "3", "4", "5", "7")) {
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
        }, () -> { }, String::valueOf, copied::add);
        keys("2");
        Buffer buffer = Buffer.empty(new Rect(0, 0, 80, 24));
        app.render(buffer);
        String raw = buffer.toAnsiStringTrimmed();
        assertFalse(raw.matches("(?s).*\u001b\\[[0-9;]*(3|4|9)[0-7][;m].*") || raw.contains("38;5") || raw.contains("48;5"));
        assertTrue(raw.contains("▌"));
    }

    @Test
    void rules() {
        keys("4", "n");
        app.paste("block ads.example");
        keys("Enter", "n");
        app.paste("direct example.com");
        keys("Enter");
        assertEquals(List.of("block suffix ads.example", "direct suffix example.com"),
                app.rules().rules().stream().map(Object::toString).toList());
        keys("Down", "K", "Space");
        assertEquals(List.of("off direct suffix example.com", "block suffix ads.example"),
                app.rules().rules().stream().map(Object::toString).toList());
        keys("t");
        app.paste("https://www.ads.example/x");
        keys("Enter");
        assertTrue(draw(100, 24).contains("www.ads.example, port 443: rule 2, block suffix ads.example"), draw(100, 24));
        keys("t");
        app.paste("192.168.1.1:80");
        keys("Enter");
        assertTrue(draw(100, 24).contains("192.168.1.1, port 80: private network, direct"));
        // The cursor is on the rule for private networks now.
        keys("Space");
        assertFalse(app.settings().bypassLan());
        keys("Home", "d", "y");
        assertEquals(1, app.rules().rules().size());
        keys("n");
        app.paste("direct firefox");
        keys("Enter");
        assertTrue(draw(100, 24).contains("say what \"firefox\" is"));
        keys("Esc", "e");
        assertTrue(app.takeAside().orElseThrow() instanceof App.Aside.Edit);
    }

    @Test
    void connections() {
        demo();
        app.connections(List.of(new CoreApi.Connection("c1", "www.example.com", 443, "tcp", "firefox", "s2", 100, 2000, "2026-01-01"),
                new CoreApi.Connection("c2", "192.0.2.7", 53, "udp", "", "direct", 9000, 9000, "2026-01-02")));
        keys("5");
        String screen = draw(80, 24);
        assertTrue(screen.contains("www.example.com:443") && screen.contains("Paris"), screen);
        assertTrue(screen.contains("192.0.2.7:53 udp"), screen);
        keys("/", "e", "x", "a", "Enter", "y");
        assertEquals(List.of("www.example.com"), copied);
        keys("n");
        assertTrue(draw(80, 24).contains("direct suffix www.example.com"));
        keys("Esc", "Space");
        app.connections(List.of());
        assertTrue(draw(80, 24).contains("www.example.com:443"), "the list is paused");
        keys("Space");
        assertFalse(draw(80, 24).contains("www.example.com:443"));
    }

    @Test
    void logs() {
        LogsScreen logs = new LogsScreen(app);
        logs.add(List.of("INFO[0001] started", "ERROR[0002] dial failed", LogsScreen.clean("\u001b[33mWARN\u001b[0m[0003] slow"),
                "2026/12/27 12:54:58.1 [Debug] kcp: closing", "2026/12/27 12:54:58.1 [Warning] kcp: lost"));
        assertEquals(5, texts(logs).size());
        press(logs, "v");
        assertEquals(3, texts(logs).size());
        press(logs, "v");
        assertTrue(texts(logs).getFirst().contains("dial failed"));
        press(logs, "Y");
        assertEquals("ERROR[0002] dial failed\n", copied.getFirst());
        press(logs, "v");
        logs.add(IntStream.range(0, 5000).mapToObj(i -> "INFO line " + i).toList());
        assertTrue(texts(logs).getLast().contains("INFO line 4999"), "the newest line is in view");
        logs.key("PageUp");
        logs.add(List.of("INFO newest"));
        assertFalse(String.join("", texts(logs)).contains("newest"), "reading older lines is not disturbed");
    }

    private static void press(Screen screen, String key) {
        screen.actions().stream().filter(a -> a.key().equals(key)).findFirst().orElseThrow().run().run();
    }

    private static List<String> texts(Screen screen) {
        Buffer buffer = Buffer.empty(new Rect(0, 0, 80, 20));
        screen.render(new Canvas(buffer, Look.of(true)), buffer.area());
        return buffer.toAnsiStringTrimmed().replaceAll("\u001b\\[[0-9;:]*m", "").lines().skip(2).filter(l -> !l.isBlank()).toList();
    }

    @Test
    void settings() {
        keys("7", "Enter", "Ctrl+u", "8", "0", "Enter");
        assertTrue(draw(80, 24).contains("port must be a number"));
        keys("Enter", "Ctrl+u", "3", "0", "0", "0", "Enter", "Down", "Enter");
        assertEquals(3000, app.settings().port());
        assertTrue(app.settings().allowLan());
        String screen = draw(80, 24);
        assertTrue(screen.contains("3000") && screen.contains("changed"), screen);
        keys("x");
        assertFalse(app.settings().allowLan());
        keys("c");
        assertTrue(draw(80, 24).contains("[doctor]"));
    }

    @Test
    void aBrokenFileIsExplainedAndTheRestGoesOn() throws Exception {
        demo();
        Path file = Paths.of(env).settingsFile();
        java.nio.file.Files.createDirectories(file.getParent());
        java.nio.file.Files.writeString(file, "port = many\n");
        app.reload();
        assertTrue(draw(200, 24).contains("line 1: port must be a number"));
        app.close();
        keys("2");
        assertTrue(draw(80, 24).contains("Frankfurt"));
    }

    /** Clicks on the first row that has this text. */
    void clickOn(String text) {
        List<String> lines = draw(80, 24).lines().toList();
        for (int y = 0; y < lines.size(); y++) {
            if (lines.get(y).contains(text)) {
                app.click(10, y);
                return;
            }
        }
        throw new AssertionError(text + " is not shown");
    }

    boolean cursorOn(String text) {
        return draw(80, 24).lines().anyMatch(l -> l.contains("▌") && l.contains(text));
    }

    @Test
    void aClickSelectsARow() {
        demo();
        keys("2");
        clickOn("Oslo");
        assertTrue(cursorOn("Oslo"));
        app.connections(List.of(new CoreApi.Connection("c1", "one.example", 443, "tcp", "", "s2", 1, 1, "2026-01-02"),
                new CoreApi.Connection("c2", "two.example", 443, "tcp", "", "s2", 1, 1, "2026-01-01")));
        keys("5");
        clickOn("two.example");
        assertTrue(cursorOn("two.example"));
    }

    @Test
    void aClickBesideABoxDoesNothing() {
        keys("7", "Enter", "Ctrl+u", "4", "0", "0", "0");
        draw(80, 24);
        app.click(3, 3);
        assertEquals(2080, app.settings().port());
        assertTrue(draw(80, 24).contains("4000"));
    }

    @Test
    void lateBoxesWaitForTheUser() {
        demo();
        keys("3", "r", "x");
        app.report("Looking for problems", "doctor");
        assertTrue(draw(80, 24).contains("Workx") && !draw(80, 24).contains("[doctor]"));
        keys("Esc");
        assertTrue(draw(80, 24).contains("[doctor]"));
    }

    @Test
    void anAnswerThatFailsIsNotLost() {
        keys("4", "n");
        app.paste("direct firefox");
        keys("Enter");
        String screen = draw(80, 24);
        assertTrue(screen.contains("› direct firefox") && screen.contains("✕ say what"), screen);
        keys("Ctrl+u");
        app.paste("direct process firefox");
        keys("Enter");
        assertEquals(1, app.rules().rules().size());
    }

    /** Work that has not ended yet refuses more of its kind. */
    @Test
    void movingTwiceQuicklyKeepsTheCursorOnTheRule() {
        for (String site : List.of("a", "b", "c", "d")) {
            app.actions().rules(r -> r.with(r.entries().size(), io.github.sepgh.chiddify.model.Rule.parse("direct " + site + ".example")));
        }
        List<Runnable> waiting = new ArrayList<>();
        app = new App(new Actions(env), Look.of(true), new App.Jobs() {
            @Override
            public Runnable start(Runnable work) {
                waiting.add(work);
                return () -> { };
            }

            @Override
            public void post(Runnable change) {
                change.run();
            }
        }, () -> { }, String::valueOf, copied::add);
        keys("4", "Down", "Down", "Down", "K", "K");
        assertTrue(cursorOn("d.example"));
        waiting.forEach(Runnable::run);
        assertTrue(cursorOn("d.example"));
        assertEquals("direct suffix d.example", app.rules().rules().get(2).toString());
    }

    @Test
    void hostileTextIsDrawnAsText() {
        store.update(s -> s.withProfile(profile("p1", "Bad", List.of(new Server("s1", "Bad", false,
                Json.object("type", "vless", "server", "e.example\u009b31mRED\u202ex", "server_port", 443L), null, false, false)))));
        app.reload();
        keys("2", "Down", "i");
        String screen = draw(80, 24);
        assertTrue(screen.contains("e.example"), screen);
        assertEquals(List.of(), screen.replaceAll("\\R", "").chars().filter(c -> Character.isISOControl(c) || c == 0x202e)
                .mapToObj(Integer::toHexString).toList());
    }

    @Test
    void aFileInTheHomeDirectoryCanBeAdded() throws Exception {
        java.nio.file.Files.writeString(home.resolve("servers.txt"),
                "vless://11111111-2222-3333-4444-555555555555@192.0.2.1:443?security=tls&sni=a.test&type=ws&path=a#Berlin\n");
        keys("a");
        app.paste("~/servers.txt");
        keys("Enter");
        assertEquals("Berlin", store.read().profiles().getFirst().servers().getFirst().name());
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

    /** TUN stays only when somebody says so in time. */
    @Test
    void tunNeedsAnAnswer() {
        List<String> done = new ArrayList<>();
        boolean[] outdated = {true};
        actions = new Actions(env) {
            @Override
            public CoreService service(boolean toStart) {
                return new CoreService(null, paths(), "none", true);
            }

            @Override
            public boolean serviceOutdated() {
                return outdated[0];
            }

            @Override
            public CoreService.Running tryTun() {
                done.add("try");
                return new CoreService.Running(null, 0, 1, 2080, true, Map.of());
            }

            @Override
            public void keepTun() {
                done.add("keep");
            }

            @Override
            public boolean tunOff() {
                done.add("off");
                return true;
            }
        };
        open();
        demo();
        keys("T");
        assertTrue(draw(80, 24).contains("Renew it now?"));
        assertEquals(List.of(), done);
        keys("Esc");
        outdated[0] = false;
        keys("T");
        String screen = draw(80, 24);
        assertTrue(screen.contains("Does your network still work") && screen.contains("TUN   rule"), screen);
        keys("x", "Enter", "y");
        later.removeFirst().run();
        assertEquals(List.of("try", "keep"), done);
        keys("T");
        assertEquals(List.of("try", "keep", "off"), done);
        app.connection(java.util.Optional.empty());
        keys("T");
        later.removeFirst().run();
        assertEquals(List.of("try", "keep", "off", "try", "off"), done);
        assertFalse(draw(80, 24).contains("Does your network"));
    }

    /** The question appears whenever the core is ready, also in the middle of a link that somebody types. */
    @Test
    void tunDoesNotTakeAnAnswerFromSomebodyWhoIsTyping() {
        List<String> done = new ArrayList<>();
        actions = new Actions(env) {
            @Override
            public void keepTun() {
                done.add("keep");
            }
        };
        open();
        demo();
        keys("a", "v", "l");
        app.open(new Trial(app, app.overlay(), true));
        keys("y", "n");
        String top = draw(80, 24).lines().findFirst().orElseThrow();
        app.click(top.indexOf("3 "), 0);
        String screen = draw(80, 24);
        assertTrue(screen.contains("Does your network"), screen);
        app.endTrial(true);
        assertEquals(List.of("keep"), done);
        assertTrue(draw(80, 24).contains("vl"));
    }

    @Test
    void tunWithoutItsServiceOffersToInstallIt() {
        demo();
        keys("T");
        assertTrue(draw(80, 24).contains("needs chiddify's system service"));
        keys("y");
        assertEquals(new App.Aside.Command(List.of("service", "install")), app.takeAside().orElseThrow());
        // The installation did not work, so TUN does not start.
        app.back();
        assertFalse(draw(80, 24).contains("Does your network"));
    }

    @Test
    void newsOfANewVersion() throws Exception {
        demo();
        Actions real = new Actions(env);
        real.lookForNews(() -> java.util.Optional.of("99.0.0"));
        real.lookForNews(() -> {
            throw new AssertionError("only once a day");
        });
        app.reload();
        assertTrue(draw(100, 30).contains("chiddify 99.0.0 is out"));
        java.nio.file.Files.writeString(real.paths().newsFile(), "{\"checked\":0,\"version\":\"0.0.1\"}");
        assertEquals(java.util.Optional.empty(), real.news());
    }

    @Test
    void subscriptionsAreDueByTheProvidersInterval() {
        long now = Instant.now().getEpochSecond();
        List<Profile> due = new ArrayList<>();
        for (long[] c : new long[][] {{12, 11, 0}, {12, 13, 0}, {0, 23, 0}, {0, 25, 0}, {12, 0, 1}, {12, 2, 1}}) {
            due.add(new Profile("p" + due.size(), "n" + due.size(), "https://example.test/", null, c[0], true, List.of(),
                    List.of(), null, null, null, now, now - c[1] * 3600 - 5, c[2] == 0 ? null : "no answer"));
        }
        assertEquals(List.of("p1", "p3", "p5"),
                Actions.subscriptions(new State(due, State.AUTO, "rule", false, false), true).stream().map(Profile::id).toList());
    }

    @Test
    void plainIcons() {
        demo();
        assertTrue(draw(80, 24).contains("○"));
        app.actions().set("plain_icons", "yes");
        app.reload();
        for (String key : List.of("1", "2", "3", "4", "5", "7", "?")) {
            keys(key);
            String screen = draw(80, 24);
            assertTrue(screen.chars().noneMatch(c -> "●○◌…↓↑·›✕▌─│├┤╭╮╰╯▁█▓░↯★".indexOf(c) >= 0), screen);
        }
    }

    @Test
    void aQrCodeNeedsRoom() {
        demo();
        app.open(new QrCode(app, "Oslo", java.util.Collections.nCopies(30, "█".repeat(60))));
        assertTrue(draw(80, 24).contains("too small"));
        assertTrue(draw(80, 40).contains("█".repeat(60)));
        keys("Esc");
        assertFalse(draw(80, 40).contains("█".repeat(60)));
    }

    /** The server of a subscription stays, because its next update would undo the change. */
    @Test
    void editedServers() {
        Actions real = app.actions();
        real.add((Input.Entries) Actions.read("trojan://pw@example.com:443?sni=a.example#Oslo"), null);
        store.update(s -> s.withProfile(profile("p1", "Work", s.active())).withoutProfile(Actions.LOCAL));
        Server oslo = real.state().active().getFirst();
        long before = real.state().active().size();
        Server mine = real.edited(oslo, real.json(oslo).replace("Oslo", "Mine"));
        assertEquals(before + 1, real.state().active().size());
        real.use(mine.id());
        Server again = real.edited(mine, real.json(mine).replace("\"Mine\"", "\"Other\"").replaceFirst("\"server_port\": \\d+", "\"server_port\": 4444"));
        assertEquals(before + 1, real.state().active().size());
        assertEquals(4444, again.port());
        assertEquals(again.id(), real.state().selected());
        assertThrows(Failure.class, () -> real.edited(again, "{}"));
        assertThrows(Failure.class, () -> real.edited(again, real.json(again).replace("4444", "\"x\"")));
    }

    /** The core does not start when a server connects through one that is not there. */
    @Test
    void aServerThatOthersConnectThrough() {
        Actions real = app.actions();
        String one = "{\"type\":\"trojan\",\"server\":\"example.com\",\"password\":\"pw\",\"tls\":{\"enabled\":true},";
        real.add((Input.Entries) Actions.read("{\"outbounds\":[" + one + "\"tag\":\"A\",\"server_port\":443}," + one
                + "\"tag\":\"B\",\"server_port\":444,\"detour\":\"A\"}]}"), null);
        Server a = real.state().active().stream().filter(s -> s.name().equals("A")).findFirst().orElseThrow();
        Server fresh = real.edited(a, real.json(a).replace("443", "445"));
        Server b = real.state().active().stream().filter(s -> s.name().equals("B")).findFirst().orElseThrow();
        assertEquals(fresh.id(), b.detour());
        assertThrows(Failure.class, () -> real.delete(fresh));
        real.delete(b);
        real.delete(fresh);
        assertEquals(List.of(), real.state().active());
    }

    @Test
    void choosesADnsProvider() {
        keys("7");
        for (int i = 0; i < 9; i++) {
            keys("Down");
        }
        keys("Enter");
        String screen = draw(80, 24);
        assertTrue(screen.contains("DNS through the server") && screen.contains("Quad9") && screen.contains("now 1.1.1.1")
                && !screen.contains("This computer's"), screen);
        keys("Home", "Down", "Down", "Enter");
        assertEquals("quad9", app.actions().settings().remoteDns());
        // The cursor starts on what is set now, and the last line is for an address of one's own.
        keys("Enter", "Enter");
        assertEquals("quad9", app.actions().settings().remoteDns());
        keys("Enter", "End", "Enter", "9", ".", "9", ".", "9", ".", "1", "0", "Enter");
        assertEquals("9.9.9.10", app.actions().settings().remoteDns());
        keys("Down", "Enter");
        assertTrue(draw(80, 24).contains("This computer's"));
        keys("Down", "Enter");
        assertEquals("cloudflare", app.actions().settings().directDns());
    }

    @Test
    void theSystemProxyAndTunAreSeparate() {
        demo();
        List<String> calls = new ArrayList<>();
        actions = new Actions(env) {
            @Override
            public boolean systemProxyOn() {
                calls.add("on");
                store.update(s -> s.withSystemProxy(true));
                return false;
            }
        };
        open();
        assertTrue(draw(100, 30).contains("TUN off, proxy off"), draw(100, 30));
        keys("P");
        assertEquals(List.of("on"), calls);
        assertTrue(draw(100, 30).contains("TUN off, proxy on"));
        assertTrue(draw(100, 30).contains("from the next connection"));
        store.update(s -> s.withTun(true));
        app.reload();
        assertTrue(draw(100, 30).contains("TUN on, proxy on"));
        keys("P");
        assertTrue(draw(100, 30).contains("TUN on, proxy off"));
        assertTrue(store.read().tun());
        assertFalse(store.read().systemProxy());
    }

    @Test
    void theSystemProxyNeedsADesktop() {
        demo();
        keys("P");
        assertTrue(draw(100, 30).contains("this system has no proxy setting"), draw(100, 30));
        assertFalse(store.read().systemProxy());
    }
}
