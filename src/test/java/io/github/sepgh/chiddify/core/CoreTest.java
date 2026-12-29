package io.github.sepgh.chiddify.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.sun.net.httpserver.HttpServer;
import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.RealCore;
import io.github.sepgh.chiddify.importer.CoreParser;
import io.github.sepgh.chiddify.importer.Importer;
import io.github.sepgh.chiddify.importer.Input;
import io.github.sepgh.chiddify.importer.InputReader;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.model.Profile;
import io.github.sepgh.chiddify.model.Rule;
import io.github.sepgh.chiddify.model.Server;
import io.github.sepgh.chiddify.model.State;
import io.github.sepgh.chiddify.store.Lists;
import io.github.sepgh.chiddify.store.Paths;
import io.github.sepgh.chiddify.store.Settings;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Runs the real core. Its "servers" are a second core on this machine. */
class CoreTest {
    /** The one site the far server lets through. The core's delay test needs a real https site. */
    static final String TEST_SITE = "www.gstatic.com";

    @TempDir Path home;
    Path binary;
    Paths paths;
    CoreService service;
    Process far;
    HttpServer web;
    Settings settings;
    State state;

    @BeforeEach
    void setUp() throws Exception {
        binary = RealCore.path();
        paths = Paths.of(Map.of("HOME", home.toString()));
        service = new CoreService(binary, paths, "chiddify-test-" + ProcessHandle.current().pid(), false);
        web = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        web.createContext("/", e -> {
            e.sendResponseHeaders(204, -1);
            e.close();
        });
        web.start();
        settings = new Settings(freePort(), false, "1.1.1.1", "system",
                "http://127.0.0.1:" + web.getAddress().getPort() + "/", "warn");
        int port = freePort();
        Path config = home.resolve("far.json");
        Files.writeString(config, Json.write(Json.object("log", Json.object("level", "error"), "inbounds",
                List.of(Json.object("type", "socks", "listen", "127.0.0.1", "listen_port", (long) port)), "outbounds",
                List.of(Json.object("type", "direct", "tag", "d")), "route", Json.object("rules",
                List.of(Json.object("ip_cidr", List.of("127.0.0.0/8"), "outbound", "d"),
                        Json.object("domain", List.of(TEST_SITE), "outbound", "d"), Json.object("action", "reject"))))));
        far = new ProcessBuilder(binary.toString(), "srun", "-c", config.toString()).directory(home.toFile())
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        for (int i = 0; ; i++) {
            try (java.net.Socket up = new java.net.Socket(InetAddress.getLoopbackAddress(), port)) {
                break;
            } catch (java.io.IOException e) {
                assertTrue(i < 100 && far.isAlive(), "the far server did not start");
                Thread.sleep(50);
            }
        }
        Input.Entries links = (Input.Entries) InputReader.read("socks://127.0.0.1:" + port + "#works\nsocks://127.0.0.1:"
                + freePort() + "#dead");
        List<Server> servers = new Importer(new CoreParser(binary, paths.core())).read(links, "p", false).servers();
        assertEquals(2, servers.size());
        state = State.empty().withProfile(new Profile("p", "P", null, null, 0, true, servers, List.of(), null, null,
                null, 0, 0, null));
    }

    @AfterEach
    void tearDown() throws Exception {
        if (web != null) {
            web.stop(0);
        }
        if (far != null) {
            far.destroyForcibly().waitFor();
        }
    }

    /** Below the ports that the system gives to outgoing connections, so nothing takes it before the test does. */
    static int freePort() {
        while (true) {
            int port = java.util.concurrent.ThreadLocalRandom.current().nextInt(20_000, 32_000);
            try (ServerSocket socket = new ServerSocket(port, 1, InetAddress.getLoopbackAddress())) {
                return socket.getLocalPort();
            } catch (java.io.IOException e) {
                // Another program has this one.
            }
        }
    }

    String id(String name) {
        return state.active().stream().filter(s -> s.name().equals(name)).findFirst().orElseThrow().id();
    }

    void assumeSystemd() {
        try {
            service.running();
        } catch (Failure e) {
            assumeTrue(false, e.getMessage());
        }
    }

    @Test
    void startsSwitchesAndStops() throws Exception {
        assumeSystemd();
        assertTrue(service.running().isEmpty());
        try {
            CoreService.Running running = service.start(state.withSelected(id("works")).withMode("global"), settings, false);
            assertEquals(settings.port(), running.proxyPort());
            assertTrue(running.pid() > 0 && running.since() > 1_700_000_000L);
            try (CoreApi api = new CoreApi(running.endpoint())) {
                assertEquals(id("works"), api.current(CoreConfig.SELECT));
                api.select(id("dead"));
                assertEquals(id("dead"), api.current(CoreConfig.SELECT));
                api.mode("rule");
                api.speed();
                assertEquals(0, api.totals().connections());
                // The far server is not used in direct mode, and names still work.
                api.mode("direct");
                api.select(id("dead"));
                for (String host : List.of("localhost", "127.0.0.1")) {
                    assertEquals(204, throughProxy("http://" + host + ":" + web.getAddress().getPort() + "/"));
                }
            }
            // A new start follows the saved choice, not what the core remembers.
            service.stop();
            running = service.start(state.withSelected(id("works")), settings, false);
            try (CoreApi api = new CoreApi(running.endpoint())) {
                assertEquals(id("works"), api.current(CoreConfig.SELECT));
            }
        } finally {
            service.stop();
        }
        assertTrue(service.running().isEmpty());
        assertFalse(Files.exists(paths.core().resolve("config.json")));
        service.stop();
    }

    /** The chosen server is dead, so only a rule for a direct connection gets an answer. */
    @Test
    void ownRules() throws Exception {
        assumeSystemd();
        int port = web.getAddress().getPort();
        String name = "http://localhost:" + port + "/";
        String address = "http://127.0.0.1:" + port + "/";
        Object[][] cases = {
                {List.of(), false, false}, {List.of("direct domain localhost"), true, false},
                {List.of("direct suffix localhost"), true, false}, {List.of("direct keyword calho"), true, false},
                {List.of("direct ip 127.0.0.0/8"), false, true}, {List.of("direct port " + port), true, true},
                {List.of("direct port " + (port - 1) + "-" + (port + 1)), true, true},
                {List.of("direct process java"), true, true}, {List.of("off direct process java"), false, false},
                {List.of("block domain localhost", "direct port " + port), false, true}};
        for (Object[] c : cases) {
            List<Rule> rules = ((List<?>) c[0]).stream().map(r -> Rule.parse((String) r)).toList();
            Settings own = new Settings(settings.port(), false, "1.1.1.1", "system", settings.testUrl(), "warn", false, rules);
            try {
                service.start(state.withSelected(id("dead")), own, false);
                assertEquals(c[1], answers(name), rules + " by name");
                assertEquals(c[2], answers(address), rules + " by address");
            } finally {
                service.stop();
            }
        }
    }

    boolean answers(String url) {
        try {
            return throughProxy(url) == 204;
        } catch (Exception e) {
            return false;
        }
    }

    @Test
    void connectionsCanBeListedAndClosed() throws Exception {
        assumeSystemd();
        try (ServerSocket quiet = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            CoreService.Running running = service.start(state, settings, false);
            try (CoreApi api = new CoreApi(running.endpoint());
                    java.net.Socket socket = new java.net.Socket(InetAddress.getLoopbackAddress(), settings.port())) {
                socket.setSoTimeout(5000);
                socket.getOutputStream().write(("CONNECT 127.0.0.1:" + quiet.getLocalPort() + " HTTP/1.1\r\n\r\n").getBytes());
                assertTrue(socket.getInputStream().read() > 0);
                socket.getOutputStream().write("hello".getBytes());
                List<CoreApi.Connection> all = List.of();
                for (int i = 0; i < 50 && all.isEmpty(); i++) {
                    Thread.sleep(50);
                    all = api.connections();
                }
                assertEquals(1, all.size());
                CoreApi.Connection c = all.getFirst();
                assertEquals("127.0.0.1", c.host());
                assertEquals(quiet.getLocalPort(), c.port());
                assertEquals("direct", c.through());
                api.closeConnection(c.id());
                while (socket.getInputStream().read() >= 0) {
                    // The rest of the answer to CONNECT.
                }
                assertTrue(api.connections().isEmpty());
            } finally {
                service.stop();
            }
        }
    }

    int throughProxy(String url) throws Exception {
        // Without a proxy for localhost, HttpClient would go there by itself.
        try (java.net.Socket socket = new java.net.Socket(InetAddress.getLoopbackAddress(), settings.port())) {
            socket.setSoTimeout(5000);
            socket.getOutputStream().write(("GET " + url + " HTTP/1.1\r\nHost: " + java.net.URI.create(url).getAuthority()
                    + "\r\nConnection: close\r\n\r\n").getBytes());
            String answer = new String(socket.getInputStream().readAllBytes());
            return Integer.parseInt(answer.split(" ")[1]);
        }
    }

    /** The core asks public sites where an outbound comes out. For the direct one that would tell them who the user is. */
    @Test
    void theCoreNeverLooksUpTheUsersOwnAddress() throws Exception {
        for (String host : List.of("127.0.0.1", "localhost")) {
            Settings loud = new Settings(settings.port(), false, "1.1.1.1", "system",
                    "http://" + host + ":" + web.getAddress().getPort() + "/", "debug");
            Path config = home.resolve("loud.json");
            Path log = home.resolve("loud.log");
            Files.writeString(config, Json.write(CoreConfig.build(state, loud, Endpoint.create(), null, false, null)));
            Process core = new ProcessBuilder(binary.toString(), "srun", "-c", config.toString()).directory(home.toFile())
                    .redirectErrorStream(true).redirectOutput(log.toFile()).start();
            try {
                String text = "";
                // By address the test works and lookups follow; by name the test itself fails.
                String end = host.equals("localhost") ? "MONITORING result direct: failed" : "MONITORING IP of direct: unknown";
                for (int i = 0; i < 150 && !text.contains(end); i++) {
                    Thread.sleep(100);
                    text = Files.readString(log);
                }
                assertTrue(text.contains(end), text);
                assertTrue(text.lines().filter(l -> l.contains("Failed try") && !l.contains("socks5"))
                        .allMatch(l -> l.contains("NXDOMAIN")), text);
            } finally {
                core.destroyForcibly().waitFor();
            }
        }
    }

    @Test
    void aBusyPortIsExplained() throws Exception {
        assumeSystemd();
        try (ServerSocket busy = new ServerSocket(settings.port(), 1, InetAddress.getLoopbackAddress())) {
            Failure failure = assertThrows(Failure.class, () -> service.start(state, settings, false));
            assertTrue(failure.getMessage().contains("port " + busy.getLocalPort() + " is already used"));
        }
        assertTrue(service.running().isEmpty());
    }

    @Test
    void testsWithoutAConnection() throws Exception {
        try (java.net.Socket online = new java.net.Socket()) {
            online.connect(new InetSocketAddress(TEST_SITE, 443), 5000);
        } catch (java.io.IOException e) {
            assumeTrue(false, "this test needs the internet");
        }
        Settings settings = Settings.DEFAULT;
        Map<String, OptionalLong> results = new ConcurrentHashMap<>();
        new Tester(binary, paths).test(state.active(), state, settings, Optional.empty(), (s, d) -> results.put(s.name(), d));
        assertTrue(results.get("works").isPresent());
        assertTrue(results.get("dead").isEmpty());
        assertThrows(IllegalStateException.class, () -> new Tester(binary, paths).test(state.active(), state, settings,
                Optional.empty(), (s, d) -> {
                    throw new IllegalStateException("from the caller");
                }));
        assertEquals(0, ProcessHandle.current().children().filter(p -> p.pid() != far.pid()).count());
        try (var files = Files.list(paths.core())) {
            assertTrue(files.noneMatch(f -> f.getFileName().toString().startsWith(".new")));
        }
    }

    @Test
    void referencesBetweenServersAreKept() {
        Input.Entries input = (Input.Entries) InputReader.read("""
                {"outbounds":[{"type":"socks","tag":"a","server":"192.0.2.1","server_port":1080,"detour":"b"},
                {"type":"socks","tag":"b","server":"192.0.2.2","server_port":1080}]}""");
        List<Server> servers = new Importer(new CoreParser(binary, paths.core())).read(input, "p", false).servers();
        State chained = State.empty().withProfile(state.profiles().getFirst().withServers(servers));
        Map<String, Object> config = CoreConfig.build(chained, settings, Endpoint.create(), null, false, null);
        Map<String, Object> a = Json.maps(config, "outbounds").get(3);
        assertEquals(servers.get(1).id(), a.get("detour"));
        assertNotEquals(a.get("tag"), a.get("detour"));
        assertEquals(List.of(), Json.asList(config.get("inbounds")));
    }

    /** What the core really does with TUN is tested on a whole system, by tests/e2e/service.sh. */
    @Test
    void tunTakesDnsAndHidesIpv6() {
        Map<String, Object> config = CoreConfig.build(state, settings, Endpoint.create(), Path.of("/x"), true, new Lists(Path.of("/l")));
        Map<String, Object> tun = Json.maps(config, "inbounds").get(1);
        assertEquals("tun", tun.get("type"));
        assertEquals(true, tun.get("auto_route"));
        Map<String, Object> first = Json.maps(Json.asMap(config.get("dns")), "rules").getFirst();
        assertEquals(List.of("AAAA"), first.get("query_type"));
        assertEquals("predefined", first.get("action"));
        config = CoreConfig.build(state, settings, Endpoint.create(), Path.of("/x"), false, new Lists(Path.of("/l")));
        assertEquals(1, Json.maps(config, "inbounds").size());
        assertEquals("Direct", Json.maps(Json.asMap(config.get("dns")), "rules").getFirst().get("clash_mode"));
    }

    @Test
    void listsAndFragments() {
        Settings own = settings.withRules(List.of(Rule.parse("block ads"), Rule.parse("direct country cn")));
        Map<String, Object> config = CoreConfig.build(state, own, Endpoint.create(), Path.of("/x"), false, new Lists(Path.of("/l")));
        Map<String, Object> route = Json.asMap(config.get("route"));
        assertEquals(List.of("/l/geosite-category-ads-all.srs", "/l/geosite-cn.srs", "/l/geoip-cn.srs"),
                Json.maps(route, "rule_set").stream().map(r -> r.get("path")).toList());
        String text = Json.write(route);
        assertTrue(text.contains("{\"rule_set\":[\"geosite-category-ads-all\"],\"action\":\"reject\"}"), text);
        assertTrue(text.contains("{\"domain_suffix\":[\".cn\"],\"outbound\":\"direct\"}"), text);
        assertTrue(text.contains("{\"rule_set\":[\"geosite-cn\"],\"outbound\":\"direct\"}"), text);
        assertTrue(text.contains("{\"rule_set\":[\"geoip-cn\"],\"outbound\":\"direct\"}"), text);
        String dns = Json.write(config.get("dns"));
        assertFalse(dns.contains("geoip"), dns);
        assertTrue(dns.contains("geosite-cn"), dns);
        // A core that only tests starts without any list.
        assertNull(Json.asMap(CoreConfig.build(state, own, Endpoint.create(), null, false, null).get("route")).get("rule_set"));
    }

    @Test
    void dnsProviders() {
        Settings own = new Settings(2080, false, "quad9", "google", settings.testUrl(), "warn");
        String dns = Json.write(CoreConfig.build(state, own, Endpoint.create(), null, false, null).get("dns"));
        assertTrue(dns.contains("{\"type\":\"https\",\"tag\":\"remote-dns\",\"server\":\"9.9.9.9\",\"tls\":{\"enabled\":true,"
                + "\"server_name\":\"dns.quad9.net\"},\"detour\":\"select\"}"), dns);
        assertTrue(dns.contains("{\"type\":\"udp\",\"tag\":\"direct-dns\",\"server\":\"8.8.8.8\"}"), dns);
    }

    @Test
    void noServers() {
        assertThrows(Failure.class, () -> CoreConfig.build(State.empty(), settings, Endpoint.create(), null, false, null));
    }

    @Test
    void manyAtOnce() throws Exception {
        assumeSystemd();
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(4)) {
            // Processes, because the lock is between processes.
            String program = Path.of(System.getProperty("java.home"), "bin", "java").toString();
            Path file = home.resolve("servers.json");
            Files.writeString(file, """
                    {"outbounds":[{"type":"socks","tag":"s","server":"127.0.0.1","server_port":9}]}""");
            Files.createDirectories(paths.settingsFile().getParent());
            Files.writeString(paths.settingsFile(), "port = " + settings.port());
            java.util.function.Function<List<String>, Integer> run = arguments -> {
                try {
                    List<String> command = new java.util.ArrayList<>(List.of(program, "-cp",
                            System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                            "io.github.sepgh.chiddify.cli.Main"));
                    command.addAll(arguments);
                    ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true)
                            .redirectOutput(ProcessBuilder.Redirect.appendTo(home.resolve("many.log").toFile()));
                    builder.environment().keySet().removeIf(k -> k.startsWith("XDG_") && !k.equals("XDG_RUNTIME_DIR"));
                    builder.environment().putAll(Map.of("HOME", home.toString(), "CHIDDIFY_CORE", binary.toString(),
                            "CHIDDIFY_UNIT", "chiddify-test-" + ProcessHandle.current().pid()));
                    return builder.start().waitFor();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            };
            assertEquals(0, run.apply(List.of("add", file.toString())), () -> read("many.log"));
            var ups = java.util.stream.IntStream.range(0, 4).mapToObj(i -> pool.submit(() -> run.apply(List.of("up")))).toList();
            for (var up : ups) {
                assertEquals(0, up.get(), () -> read("many.log"));
            }
            // A crashed core counts as connected, and comes back.
            long pid = service.running().orElseThrow().pid();
            ProcessHandle.of(pid).orElseThrow().destroyForcibly();
            Thread.sleep(300);
            assertEquals(0, run.apply(List.of("status")), () -> read("many.log"));
            assertNotEquals(pid, service.running().orElseThrow().pid());
        } finally {
            service.stop();
        }
    }

    String read(String file) {
        try {
            return Files.readString(home.resolve(file));
        } catch (java.io.IOException e) {
            return e.toString();
        }
    }
}
