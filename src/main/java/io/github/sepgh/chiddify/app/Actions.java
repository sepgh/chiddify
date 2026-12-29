package io.github.sepgh.chiddify.app;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.Text;
import io.github.sepgh.chiddify.Version;
import io.github.sepgh.chiddify.core.CoreApi;
import io.github.sepgh.chiddify.core.CoreBinary;
import io.github.sepgh.chiddify.core.CoreConfig;
import io.github.sepgh.chiddify.core.CoreService;
import io.github.sepgh.chiddify.core.CoreService.Running;
import io.github.sepgh.chiddify.core.SystemProxy;
import io.github.sepgh.chiddify.core.SystemService;
import io.github.sepgh.chiddify.core.Tester;
import io.github.sepgh.chiddify.importer.CoreParser;
import io.github.sepgh.chiddify.importer.ImportResult;
import io.github.sepgh.chiddify.importer.Importer;
import io.github.sepgh.chiddify.importer.Input;
import io.github.sepgh.chiddify.importer.InputReader;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.json.JsonException;
import io.github.sepgh.chiddify.model.Profile;
import io.github.sepgh.chiddify.model.Rejected;
import io.github.sepgh.chiddify.model.Rule;
import io.github.sepgh.chiddify.model.Server;
import io.github.sepgh.chiddify.model.State;
import io.github.sepgh.chiddify.share.Link;
import io.github.sepgh.chiddify.store.Lists;
import io.github.sepgh.chiddify.store.Paths;
import io.github.sepgh.chiddify.store.Rules;
import io.github.sepgh.chiddify.store.SafeFiles;
import io.github.sepgh.chiddify.store.Settings;
import io.github.sepgh.chiddify.store.StateStore;
import io.github.sepgh.chiddify.sub.Fetcher;
import io.github.sepgh.chiddify.sub.Updater;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Everything chiddify can do, without a word of output: the commands print the results and the interface draws them.
 * A problem that the user can understand is a {@link Failure}.
 */
public class Actions {
    /** The profile of servers that were added one by one. */
    public static final String LOCAL = "local";
    public static final String LOCAL_NAME = "My servers";
    private static final String TIMER = "chiddify-background.timer";
    private static final int LARGEST = 20 * 1024 * 1024;

    private final Map<String, String> env;
    private final Paths paths;
    private final StateStore store;

    public Actions(Map<String, String> env) {
        this.env = env;
        this.paths = Paths.of(env);
        this.store = new StateStore(paths);
    }

    public Paths paths() {
        return paths;
    }

    public State state() {
        return store.read();
    }

    public Settings settings() {
        return Settings.read(paths.settingsFile()).withRules(rules().rules());
    }

    public Rules rules() {
        return Rules.read(paths.rulesFile());
    }

    /** Changes the newest rules, which an editor may have changed too. */
    public void rules(UnaryOperator<Rules> change) {
        change.apply(rules()).write(paths.rulesFile());
    }

    public void set(String name, String value) {
        Settings.write(paths.settingsFile(), name, value);
    }

    public Path binary() {
        return CoreBinary.find(env);
    }

    /** Only starting needs the core's program, so the rest works without it. */
    public CoreService service(boolean toStart) {
        String own = env.get("CHIDDIFY_UNIT");
        return new CoreService(toStart ? binary() : null, paths, own == null ? "chiddify" : own,
                own == null && SystemService.installed(paths));
    }

    // Connection

    public Optional<Running> running() {
        return service(false).running();
    }

    /** Importing also works where there is no systemd session. */
    public Optional<Running> runningIfKnown() {
        try {
            return running();
        } catch (Failure e) {
            return Optional.empty();
        }
    }

    public InetSocketAddress proxy() {
        return runningIfKnown().map(Running::proxy).orElse(null);
    }

    /** @return the new connection, or empty when there was one already */
    public Optional<Running> up() {
        CoreService service = service(true);
        startTimer();
        // The state is read behind the lock everywhere here: another chiddify may just be changing it.
        return Optional.ofNullable(service.exclusively(() -> {
            State state = state();
            if (service.running().isPresent()) {
                return null;
            }
            Running now = service.start(state, settings(), tun(service, state));
            proxyOn(now);
            return now;
        }));
    }

    /** Every session starts the timer for updates in the background. This is for the one that installed chiddify. */
    private void startTimer() {
        if (!env.containsKey("CHIDDIFY_UNIT") && Files.exists(Path.of("/usr/lib/systemd/user", TIMER))) {
            try {
                new ProcessBuilder("systemctl", "--user", "--no-block", "start", TIMER).redirectErrorStream(true)
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            } catch (IOException e) {
                // The next session starts it.
            }
        }
    }

    /** @return whether there was a connection */
    public boolean down() {
        CoreService service = service(false);
        return service.exclusively(() -> {
            boolean exists = service.exists();
            if (service.system()) {
                // It would connect again.
                service.endUndo();
            }
            // First, so that programs do not ask a proxy that is gone.
            proxyOff();
            service.stop();
            return exists;
        });
    }

    /** @return the state that the new connection uses */
    public State restart() {
        CoreService service = service(true);
        return service.exclusively(() -> {
            State state = state();
            Settings settings = settings();
            boolean tun = tun(service, state);
            try {
                service.stop();
                proxyOn(service.start(state, settings, tun));
            } catch (Failure e) {
                proxyOff();
                throw e;
            }
            return state;
        });
    }

    /** Goes on with the connection of another kind of service, after the system service was installed or removed. */
    public void moveFrom(CoreService old) {
        old.exclusively(() -> {
            old.stop();
            return null;
        });
        up();
    }

    // TUN

    /** Whether the system service is there, as an older version of chiddify installed it. */
    public boolean serviceOutdated() {
        return service(false).system() && new SystemService(System.getProperty("user.name"), paths).outdated();
    }

    /** What is wrong with looking names up while TUN is on. */
    public Optional<String> namesProblem() {
        if (runningIfKnown().filter(Running::tun).isEmpty() || !CoreService.namesOutsideTunnel()) {
            return Optional.empty();
        }
        return Optional.of("names are looked up outside the tunnel, so some sites may not open; " + (serviceOutdated()
                ? "the system service is from an older version, renew it with: chiddify service install"
                : "systemd-resolved did not accept the tunnel's name server"));
    }

    /** Without its service, TUN must not quietly become a connection that most programs do not use. */
    private static boolean tun(CoreService service, State state) {
        if (state.tun() && !service.system()) {
            throw new Failure("TUN is on, and the system service that it needs is gone. Install it again with"
                    + " \"chiddify service install\", or turn TUN off with \"chiddify tun off\"");
        }
        return state.tun();
    }

    /**
     * Connects with TUN for a trial. The system goes back to a connection without it soon, whatever happens to this
     * program, unless {@link #keepTun} is called.
     */
    public Running tryTun() {
        CoreService service = service(true);
        if (!service.system()) {
            throw new Failure("TUN needs the system service; install it with: chiddify service install");
        }
        return service.exclusively(() -> {
            Settings settings = settings();
            boolean connected = service.exists();
            // The system connects again when it ends the trial, and that must not be with TUN.
            State state = store.update(s -> s.withTun(false));
            service.startUndo();
            try {
                service.stop();
                Running now = service.start(state, settings, true);
                proxyOn(now);
                // The time to answer starts here.
                service.startUndo();
                return now;
            } catch (Failure e) {
                try {
                    if (connected) {
                        service.start(state, settings, false);
                    }
                } catch (Failure again) {
                    proxyOff();
                    throw again;
                }
                service.stopUndo();
                throw e;
            }
        });
    }

    /** Keeps the TUN connection that {@link #tryTun} made, for later connections too. */
    public void keepTun() {
        CoreService service = service(false);
        service.exclusively(() -> {
            boolean inTime = service.running().filter(Running::tun).isPresent();
            if (inTime) {
                store.update(s -> s.withTun(true));
                // Last, so that TUN also goes off when something above fails.
                inTime = service.stopUndo();
            }
            if (!inTime) {
                store.update(s -> s.withTun(false));
                throw new Failure("the answer came too late; TUN is off again");
            }
            return null;
        });
    }

    /** @return whether there is a connection, which has no TUN now */
    public boolean tunOff() {
        CoreService service = service(false);
        return service.exclusively(() -> {
            State state = store.update(s -> s.withTun(false));
            boolean connected = service.exists();
            if (service.system()) {
                if (connected && mayHaveTun(service)) {
                    // The network comes first. A mistake in the settings only shows after that.
                    try {
                        service.stop();
                        proxyOn(service(true).start(state, settings(), false));
                    } catch (Failure e) {
                        proxyOff();
                        throw e;
                    }
                }
                // Last: until here, the system turns TUN off when this program cannot.
                service.stopUndo();
            }
            return connected;
        });
    }

    private static boolean mayHaveTun(CoreService service) {
        try {
            return service.running().map(Running::tun).orElse(true);
        } catch (Failure e) {
            return true;
        }
    }

    /** Other programs that take all traffic, by the names of their network interfaces. Two of them get in each other's way. */
    public static List<String> otherTunnels() {
        try (Stream<Path> all = Files.list(Path.of("/sys/class/net"))) {
            return all.filter(p -> !p.getFileName().toString().equals(CoreConfig.TUN)).filter(p -> {
                try {
                    // The kernel's number for an interface that has IP packets and no hardware.
                    return Files.readString(p.resolve("type")).strip().equals("65534");
                } catch (IOException e) {
                    return false;
                }
            }).map(p -> p.getFileName().toString()).sorted().toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    // The system proxy

    private SystemProxy systemProxy() {
        return new SystemProxy(env, paths);
    }

    /**
     * Sends the programs of the desktop to the proxy, now and in later connections. TUN does not change.
     *
     * @return whether there is a connection. Without one, the desktop's setting stays as it is.
     */
    public boolean systemProxyOn() {
        CoreService service = service(false);
        return service.exclusively(() -> {
            SystemProxy proxy = systemProxy();
            Optional<Running> running = service.running();
            if (running.isPresent()) {
                proxy.on(running.get().proxyPort(), settings().bypassLan());
            } else if (!proxy.available()) {
                // This says what is missing.
                proxy.on(settings().port(), true);
            }
            store.update(s -> s.withSystemProxy(true));
            return running.isPresent();
        });
    }

    /** Gives the desktop its own proxy setting back. The connection goes on. */
    public void systemProxyOff() {
        service(false).exclusively(() -> {
            store.update(s -> s.withSystemProxy(false));
            systemProxy().off();
            return null;
        });
    }

    /**
     * Brings the desktop's setting in line with the connection, for a login and for the timer: after a power cut it
     * still names a proxy that is gone, and a connection from the start of the computer came before the desktop.
     */
    public void followConnection() {
        CoreService service = service(false);
        if (!state().systemProxy() && !systemProxy().set()) {
            return;
        }
        service.exclusively(() -> {
            // The core may be in a restart after a crash, and comes back then.
            boolean wanted = state().systemProxy() && service.exists();
            if (!wanted) {
                systemProxy().off();
            } else if (!systemProxy().set()) {
                // When it is set and different now, somebody else changed it. That stays.
                service.running().ifPresent(r -> systemProxy().on(r.proxyPort(), settings().bypassLan()));
            }
            return null;
        });
    }

    /** What is wrong with the desktop's proxy setting. */
    public Optional<String> systemProxyProblem() {
        boolean wanted = state().systemProxy();
        SystemProxy proxy = systemProxy();
        if (!wanted && !proxy.set()) {
            return Optional.empty();
        }
        Optional<Running> running = runningIfKnown();
        if (wanted && running.isPresent()) {
            return proxy.uses(running.get().proxyPort()) ? Optional.empty() : Optional.of("the system proxy is on, and the desktop"
                    + " does not use it; run this in a terminal on the desktop: chiddify system-proxy on");
        }
        return proxy.set() ? Optional.of("the desktop still sends its programs to chiddify's proxy, which is off; run this in a"
                + " terminal on the desktop: chiddify system-proxy off") : Optional.empty();
    }

    /** A connection is worth more than the desktop's setting, so {@link #systemProxyProblem} tells about a failure. */
    private void proxyOn(Running running) {
        if (state().systemProxy()) {
            try {
                systemProxy().on(running.proxyPort(), settings().bypassLan());
            } catch (Failure e) {
                // See above.
            }
        }
    }

    private void proxyOff() {
        try {
            systemProxy().off();
        } catch (Failure e) {
            // See above.
        }
    }

    // Ready-made lists

    /**
     * Downloads the lists that rules need, through the connection. The core reads them at once. Without a connection
     * this does nothing: the user may not want the site to see their own address.
     *
     * @param old also those that are more than a week old
     * @return how many are new
     */
    public int loadLists(boolean old) {
        List<Rule> rules = settings().rules();
        Lists lists = new Lists(paths.lists());
        List<String> due = lists.due(rules, old);
        InetSocketAddress via = due.isEmpty() ? null : proxy();
        if (via == null) {
            return 0;
        }
        Failure problem = null;
        for (String name : due) {
            try {
                lists.download(name, address -> new Fetcher().file(address, via));
            } catch (IOException e) {
                problem = new Failure("the rule list " + name + " could not be loaded (" + String.valueOf(e.getMessage()).replace("the provider",
                        "the site") + "). Its rule does not work fully until then; chiddify tries again every hour");
            }
        }
        if (problem != null) {
            throw problem;
        }
        return due.size();
    }

    /** Whether a rule waits for its list. */
    public boolean listsMissing() {
        try {
            return !new Lists(paths.lists()).due(settings().rules(), false).isEmpty();
        } catch (Failure e) {
            // Whoever starts a connection hears about a mistake in the settings.
            return false;
        }
    }

    // News

    /** Looks for a new version of chiddify once a day, and remembers what it found. */
    public void lookForNews(Supplier<Optional<String>> newest) {
        long now = Instant.now().getEpochSecond();
        try {
            if (Files.exists(paths.newsFile()) && now - Json.number(Json.parseObject(Files.readString(paths.newsFile())),
                    "checked", 0) < 23 * 3600) {
                return;
            }
        } catch (IOException | JsonException e) {
            // Then look again.
        }
        String version = newest.get().orElse(Version.CURRENT);
        try {
            SafeFiles.directory(paths.state());
            SafeFiles.write(paths.newsFile(), Json.write(Json.object("checked", now, "version", version)));
        } catch (IOException e) {
            throw new Failure("cannot write to " + paths.state() + ": " + e.getMessage());
        }
    }

    /** The newer version that the last look found. */
    public Optional<String> news() {
        try {
            String version = Json.string(Json.parseObject(Files.readString(paths.newsFile())), "version", "");
            return version.matches("\\d+\\.\\d+\\.\\d+") && Version.compare(version, Version.CURRENT) > 0 ? Optional.of(version)
                    : Optional.empty();
        } catch (IOException | JsonException e) {
            return Optional.empty();
        }
    }

    /**
     * Chooses a server, also in a running connection.
     *
     * @param id a server's id or {@link State#AUTO}
     * @return whether there is a connection
     */
    public boolean use(String id) {
        store.update(s -> s.withSelected(id));
        Optional<Running> running = running();
        if (running.isPresent()) {
            try (CoreApi api = new CoreApi(running.get().endpoint())) {
                api.select(id);
            } catch (Failure e) {
                // The server was added after the core started.
                restart();
            }
        }
        return running.isPresent();
    }

    public void mode(String mode) {
        store.update(s -> s.withMode(mode));
        running().ifPresent(r -> {
            try (CoreApi api = new CoreApi(r.endpoint())) {
                api.mode(mode);
            }
        });
    }

    /** @param result called on this thread for each server; an interrupt ends the test */
    public void test(List<Server> servers, BiConsumer<Server, OptionalLong> result) {
        new Tester(binary(), paths).test(servers, state(), settings(), running(), result);
    }

    // Importing

    /**
     * @param added how many servers are new
     * @param known how many were there already
     */
    public record Added(Profile profile, long added, long known, List<Rejected> rejected) {}

    /** What an update changed. {@code fresh} has the problem when it failed. */
    public record Updated(Profile old, Profile fresh, long added, long removed) {}

    private Importer importer() {
        return new Importer(new CoreParser(binary(), paths.core()));
    }

    /** Like {@link #content}, for text that no shell has seen: it knows ~ for the home directory. */
    public String typed(String what) {
        String home = env.get("HOME");
        return content(what.startsWith("~/") && home != null ? home + what.substring(1) : what);
    }

    /** The input itself, or what is in the file that it names. */
    public static String content(String what) {
        try {
            if (!what.contains("://") && what.length() < 4096 && what.indexOf('\n') < 0) {
                Path file = Path.of(what);
                if (Files.isRegularFile(file)) {
                    try (InputStream stream = Files.newInputStream(file)) {
                        return text(stream);
                    }
                }
                if ((what.contains("/") || what.matches("(?i).*\\.(txt|ya?ml|json|conf)")) && Text.base64(what).isEmpty()) {
                    throw new Failure("there is no file " + Text.name(what));
                }
            }
            return what;
        } catch (InvalidPathException e) {
            return what;
        } catch (IOException e) {
            throw new Failure("cannot read " + Text.name(what) + ": " + e.getMessage());
        }
    }

    public static String text(InputStream stream) throws IOException {
        byte[] bytes = stream.readNBytes(LARGEST + 1);
        if (bytes.length > LARGEST) {
            throw new Failure("this is too large to be a list of servers");
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    /** The profile that already has this subscription. */
    public Optional<Profile> known(Input.Subscription subscription) {
        return state().profiles().stream().filter(p -> subscription.url().equals(p.url())).findFirst();
    }

    public Added add(Input.Subscription subscription, String name, String userAgent) {
        byte[] random = new byte[6];
        new SecureRandom().nextBytes(random);
        Profile created = new Updater(new Fetcher(), importer()).create("p" + HexFormat.of().formatHex(random),
                subscription.url(), name, userAgent, proxy());
        Profile saved = created.withName(free(created.name(), created.id()));
        store.update(s -> s.withProfile(saved));
        return new Added(saved, saved.visible().size(), 0, saved.rejected());
    }

    /** @param name for the only server among the entries, or null */
    public Added add(Input.Entries entries, String name) {
        ImportResult result = importer().read(entries, LOCAL, false);
        List<Server> fresh = new ArrayList<>(result.servers());
        if (name != null) {
            if (result.usable() != 1) {
                throw new Failure(Failure.USAGE, "a name needs exactly one server");
            }
            fresh.replaceAll(s -> s.helper() ? s : s.withName(name));
        }
        long[] added = {0};
        State state = store.update(s -> {
            Profile old = s.profiles().stream().filter(p -> p.id().equals(LOCAL)).findFirst().orElse(emptyLocal());
            List<Server> all = new ArrayList<>(old.servers());
            Set<String> ids = all.stream().map(Server::id).collect(Collectors.toSet());
            added[0] = 0;
            for (Server server : fresh) {
                if (ids.add(server.id())) {
                    all.add(server);
                    added[0] += server.helper() ? 0 : 1;
                }
            }
            return fresh.isEmpty() ? s : s.withProfile(old.withServers(List.copyOf(all)));
        });
        Profile local = state.profiles().stream().filter(p -> p.id().equals(LOCAL)).findFirst().orElse(null);
        return new Added(local, added[0], result.usable() - added[0], result.rejected());
    }

    /** Commands find profiles by name, so two never share one. */
    private String free(String wanted, String id) {
        Set<String> taken = new HashSet<>(Set.of(LOCAL, LOCAL_NAME.toLowerCase(Locale.ROOT)));
        state().profiles().stream().filter(o -> !o.id().equals(id))
                .forEach(o -> taken.addAll(List.of(o.id(), o.name().toLowerCase(Locale.ROOT))));
        String name = wanted;
        for (int i = 2; taken.contains(name.toLowerCase(Locale.ROOT)); i++) {
            name = wanted + " (" + i + ")";
        }
        return name;
    }

    // Profiles

    /** The subscriptions that are in use. */
    public static List<Profile> subscriptions(State state, boolean onlyDue) {
        long now = Instant.now().getEpochSecond();
        return state.profiles().stream().filter(Profile::subscription).filter(Profile::enabled)
                .filter(p -> !onlyDue || now - p.checked() >= hours(p) * 3600).toList();
    }

    /** How long to wait for the next update: what the provider says, or a day. After a failure, an hour. */
    private static long hours(Profile p) {
        return p.problem() != null ? 1 : p.intervalHours() > 0 ? p.intervalHours() : 24;
    }

    public Updated update(Profile old, InetSocketAddress via) {
        Profile fresh = new Updater(new Fetcher(), importer()).update(old, via);
        // It may have been removed while the download ran.
        store.update(s -> s.profiles().stream().anyMatch(p -> p.id().equals(fresh.id())) ? Updater.merge(s, fresh) : s);
        Set<String> before = old.visible().stream().map(Server::id).collect(Collectors.toSet());
        Set<String> after = fresh.visible().stream().map(Server::id).collect(Collectors.toSet());
        return new Updated(old, fresh, after.stream().filter(id -> !before.contains(id)).count(),
                before.stream().filter(id -> !after.contains(id)).count());
    }

    public void remove(Profile profile) {
        store.update(s -> s.withoutProfile(profile.id()));
    }

    public void enable(Profile profile, boolean enabled) {
        change(profile.id(), p -> p.withEnabled(enabled));
    }

    /** @return the name it got, which has a number when another profile has the wanted one */
    public String rename(Profile profile, String wanted) {
        String name = Text.name(wanted);
        if (name.isEmpty()) {
            throw new Failure("the name is empty");
        }
        String free = profile.id().equals(LOCAL) && name.equalsIgnoreCase(LOCAL_NAME) ? LOCAL_NAME : free(name, profile.id());
        change(profile.id(), p -> p.withName(free));
        return free;
    }

    /** @param by -1 for up, 1 for down */
    public void move(Profile profile, int by) {
        store.update(s -> s.withMoved(profile.id(), by));
    }

    public void favourite(Server server, boolean value) {
        store.update(s -> s.withServer(server.id(), old -> old.withFavourite(value)));
    }

    private CoreParser parser() {
        return new CoreParser(binary(), paths.core());
    }

    /** The link for other apps, or empty when a link cannot describe this server. */
    public Optional<String> link(Server server) {
        return Link.checked(server, parser());
    }

    /** The server as the core's own JSON, with the ones that it connects through. This can always be added again. */
    public String json(Server server) {
        List<Object> outbounds = new ArrayList<>();
        List<Object> endpoints = new ArrayList<>();
        State state = state();
        Server next = server;
        for (int i = 0; next != null && i < 8; i++) {
            Map<String, Object> one = Json.object("tag", next.name());
            one.putAll(next.outbound());
            Server through = next.detour() == null ? null : state.server(next.detour()).orElse(null);
            if (through != null) {
                one.put("detour", through.name());
            }
            (next.endpoint() ? endpoints : outbounds).add(one);
            next = through;
        }
        Map<String, Object> config = Json.object();
        if (!outbounds.isEmpty()) {
            config.put("outbounds", outbounds);
        }
        if (!endpoints.isEmpty()) {
            config.put("endpoints", endpoints);
        }
        return Json.pretty(config);
    }

    /**
     * Saves an edited server. One of a subscription stays as it is, because its next update would undo the change; the
     * edited one goes to the user's own servers.
     *
     * @param text what {@link #json} gave, with changes
     * @return the new server
     */
    public Server edited(Server old, String text) {
        if (old.detour() != null) {
            throw new Failure("this server connects through another one; chiddify cannot edit it");
        }
        if (!(read(text) instanceof Input.Entries entries)) {
            throw new Failure("this is not a server");
        }
        ImportResult result = importer().read(entries, LOCAL, false);
        if (!result.rejected().isEmpty()) {
            throw new Failure("the core does not accept this: " + result.rejected().getFirst().reason());
        }
        if (result.servers().size() != 1) {
            throw new Failure("this is not one server");
        }
        Server fresh = result.servers().getFirst().withFavourite(old.favourite());
        store.update(s -> {
            Profile local = s.profiles().stream().filter(p -> p.id().equals(LOCAL)).findFirst().orElse(emptyLocal());
            List<Server> all = new ArrayList<>(local.servers());
            int at = -1;
            for (int i = 0; i < all.size(); i++) {
                if (all.get(i).id().equals(old.id())) {
                    at = i;
                }
            }
            if (all.stream().anyMatch(o -> o.id().equals(fresh.id()) && !o.id().equals(old.id()))) {
                throw new Failure("you already have this server");
            }
            if (at >= 0) {
                all.set(at, fresh);
                all.replaceAll(o -> old.id().equals(o.detour()) ? o.withDetour(fresh.id()) : o);
            } else {
                all.add(fresh);
            }
            State changed = s.withProfile(local.withServers(List.copyOf(all)));
            return at >= 0 && s.selected().equals(old.id()) ? changed.withSelected(fresh.id()) : changed;
        });
        return fresh;
    }

    private static Profile emptyLocal() {
        return new Profile(LOCAL, LOCAL_NAME, null, null, 0, true, List.of(), List.of(), null, null, null, 0, 0, null);
    }

    /** Deletes a server that was added by hand. The next update would bring back one of a subscription. */
    public void delete(Server server) {
        state().profiles().stream().flatMap(p -> p.servers().stream()).filter(s -> server.id().equals(s.detour())).findFirst()
                .ifPresent(s -> {
                    throw new Failure("\"" + s.name() + "\" connects through this server; delete that one first");
                });
        change(LOCAL, p -> p.withServers(p.servers().stream().filter(s -> !s.id().equals(server.id())).toList()));
    }

    private void change(String id, UnaryOperator<Profile> change) {
        store.update(s -> s.profiles().stream().filter(p -> p.id().equals(id)).findFirst()
                .map(p -> s.withProfile(change.apply(p))).orElse(s));
    }

    /** A number that is another one after the saved data, settings or rules changed. */
    public long changed() {
        return 31 * (31 * paths.stateFile().toFile().lastModified() + paths.settingsFile().toFile().lastModified())
                + paths.rulesFile().toFile().lastModified();
    }

    public static Input read(String text) {
        return InputReader.read(text);
    }
}
