package io.github.sepgh.chiddify.cli;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.Text;
import io.github.sepgh.chiddify.Version;
import io.github.sepgh.chiddify.core.CoreApi;
import io.github.sepgh.chiddify.core.CoreBinary;
import io.github.sepgh.chiddify.core.CoreService;
import io.github.sepgh.chiddify.core.CoreService.Running;
import io.github.sepgh.chiddify.core.Tester;
import io.github.sepgh.chiddify.importer.CoreParser;
import io.github.sepgh.chiddify.importer.ImportResult;
import io.github.sepgh.chiddify.importer.Importer;
import io.github.sepgh.chiddify.importer.Input;
import io.github.sepgh.chiddify.importer.InputReader;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.model.Profile;
import io.github.sepgh.chiddify.model.Rejected;
import io.github.sepgh.chiddify.model.Server;
import io.github.sepgh.chiddify.model.State;
import io.github.sepgh.chiddify.model.Usage;
import io.github.sepgh.chiddify.store.Paths;
import io.github.sepgh.chiddify.store.Settings;
import io.github.sepgh.chiddify.store.StateStore;
import io.github.sepgh.chiddify.sub.Fetcher;
import io.github.sepgh.chiddify.sub.Updater;
import io.github.sepgh.chiddify.update.Checksum;
import io.github.sepgh.chiddify.update.Installer;
import io.github.sepgh.chiddify.update.ReleaseSite;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** What each command does. */
final class Commands {
    /** The profile for servers that were added by hand. */
    static final String LOCAL = "local";
    private static final String LOCAL_NAME = "My servers";
    private static final int LARGEST = 20 * 1024 * 1024;
    private static final String JSON = "--json";

    private final Map<String, String> env;
    private final Paths paths;
    private final StateStore store;
    private final InputStream in;
    private final Out out;

    Commands(Map<String, String> env, InputStream in, Out out) {
        this.env = env;
        this.paths = Paths.of(env);
        this.store = new StateStore(paths);
        this.in = in;
        this.out = out;
    }

    int run(String command, List<String> rest) {
        return switch (command) {
            case "up" -> up(new Arguments(command, rest, Set.of(), Set.of()));
            case "down" -> down(new Arguments(command, rest, Set.of(), Set.of()));
            case "restart" -> restart(new Arguments(command, rest, Set.of(), Set.of()));
            case "status" -> status(new Arguments(command, rest, Set.of(JSON), Set.of()));
            case "use" -> use(new Arguments(command, rest, Set.of(), Set.of()));
            case "mode" -> mode(new Arguments(command, rest, Set.of(), Set.of()));
            case "list" -> list(new Arguments(command, rest, Set.of(JSON), Set.of("--profile")));
            case "test" -> test(new Arguments(command, rest, Set.of(JSON, "--all"), Set.of()));
            case "add" -> add(new Arguments(command, rest, Set.of(JSON), Set.of("--name", "--user-agent")));
            case "sub" -> sub(rest);
            case "logs" -> logs(new Arguments(command, rest, Set.of("-f"), Set.of()));
            case "env" -> variables(new Arguments(command, rest, Set.of(), Set.of()));
            case "update" -> updates().update(new Arguments(command, rest,
                    Set.of(JSON, "--check", "--rollback", "--yes"), Set.of()));
            case UpdateCommand.AS_ROOT -> updates().asRoot(rest);
            case "doctor" -> doctor(new Arguments(command, rest, Set.of(JSON), Set.of()));
            default -> throw new Failure(Failure.USAGE,
                    "unknown command \"" + Text.name(command) + "\"; see: chiddify --help");
        };
    }

    private UpdateCommand updates() {
        return new UpdateCommand(paths, in, out, () -> new ReleaseSite(Version.UPDATE_URL, Version.UPDATE_KEYS, proxy()),
                new Installer(), () -> running().isPresent());
    }

    private Path binary() {
        return CoreBinary.find(env);
    }

    /** Only {@code start} needs the core's program, so the rest works without it. */
    private CoreService service(boolean toStart) {
        return new CoreService(toStart ? binary() : null, paths, env.getOrDefault("CHIDDIFY_UNIT", "chiddify"));
    }

    private Settings settings() {
        return Settings.read(paths.settingsFile());
    }

    private Importer importer() {
        return new Importer(new CoreParser(binary(), paths.core()));
    }

    private Running connected() {
        return service(false).running().orElseThrow(() -> new Failure(Failure.NOT_CONNECTED,
                "not connected; connect with: chiddify up"));
    }

    // Connection

    private int up(Arguments arguments) {
        arguments.none();
        CoreService service = service(true);
        State state = store.read();
        Settings settings = settings();
        Running running = service.exclusively(() -> service.running().isPresent() ? null : service.start(state, settings));
        if (running == null) {
            out.line("Already connected.");
            return 0;
        }
        out.line(out.paint(Out.SUCCESS, "Connected") + " through " + chosen(state) + ".");
        out.line("Proxy for HTTP and SOCKS5: 127.0.0.1:" + running.proxyPort());
        return 0;
    }

    private int down(Arguments arguments) {
        arguments.none();
        CoreService service = service(false);
        boolean was = service.exclusively(() -> {
            boolean exists = service.exists();
            service.stop();
            return exists;
        });
        out.line(was ? "Disconnected." : "Not connected.");
        return 0;
    }

    private int restart(Arguments arguments) {
        arguments.none();
        CoreService service = service(true);
        State state = store.read();
        Settings settings = settings();
        restart(service, state, settings);
        out.line(out.paint(Out.SUCCESS, "Connected") + " through " + chosen(state) + ".");
        return 0;
    }

    private static void restart(CoreService service, State state, Settings settings) {
        service.exclusively(() -> {
            service.stop();
            return service.start(state, settings);
        });
    }

    private static String chosen(State state) {
        return state.server(state.selected()).map(Server::name).orElse("the fastest server");
    }

    private int status(Arguments arguments) {
        arguments.none();
        State state = store.read();
        Optional<Running> running = service(false).running();
        if (running.isEmpty()) {
            if (arguments.has(JSON)) {
                out.json(Json.object("connected", false, "mode", state.mode(), "selected", selectedName(state)));
            } else {
                out.line("Not connected.");
            }
            return Failure.NOT_CONNECTED;
        }
        Running core = running.get();
        try (CoreApi api = new CoreApi(core.endpoint())) {
            String current = api.current("select");
            if (current.equals(State.AUTO)) {
                current = api.current(State.AUTO);
            }
            CoreApi.Totals totals = api.totals();
            CoreApi.Speed speed = api.speed();
            // The core may still have servers that an update replaced, so it is asked first.
            String name = core.names().get(current);
            long uptime = Math.max(Instant.now().getEpochSecond() - core.since(), 0);
            if (arguments.has(JSON)) {
                out.json(Json.object("connected", true, "mode", state.mode(), "selected", selectedName(state), "server",
                        name, "proxy", "127.0.0.1:" + core.proxyPort(), "uptime_seconds",
                        uptime, "upload_bytes", totals.up(), "download_bytes", totals.down(), "upload_speed", speed.up(),
                        "download_speed", speed.down(), "connections", (long) totals.connections()));
                return 0;
            }
            out.line(out.paint(Out.SUCCESS, "Connected") + " for " + Out.duration(uptime));
            out.field("Server", (name == null ? "not chosen yet" : name) + (state.selected().equals(State.AUTO) ? " (automatic)" : ""));
            out.field("Mode", state.mode());
            out.field("Proxy", "127.0.0.1:" + core.proxyPort() + " (HTTP and SOCKS5)");
            out.field("Speed", "down " + Out.bytes(speed.down()) + "/s, up " + Out.bytes(speed.up()) + "/s");
            out.field("Traffic", "down " + Out.bytes(totals.down()) + ", up " + Out.bytes(totals.up()));
            return 0;
        }
    }

    private static String selectedName(State state) {
        return state.server(state.selected()).map(Server::name).orElse(State.AUTO);
    }

    private int use(Arguments arguments) {
        String wanted = arguments.one("which server, or \"auto\"");
        String id = wanted.equals(State.AUTO) ? State.AUTO : find(store.read(), wanted).id();
        State state = store.update(s -> s.withSelected(id));
        Optional<Running> running = service(false).running();
        if (running.isPresent()) {
            try (CoreApi api = new CoreApi(running.get().endpoint())) {
                api.select(id);
            } catch (Failure e) {
                // The server was added after the core started.
                restart(service(true), state, settings());
            }
        }
        out.line("Using " + chosen(state) + (running.isPresent() ? "." : " at the next connection."));
        return 0;
    }

    private int mode(Arguments arguments) {
        String wanted = arguments.one("a mode: " + String.join(", ", State.MODES)).toLowerCase(Locale.ROOT);
        if (!State.MODES.contains(wanted)) {
            throw arguments.usage("the mode is one of " + String.join(", ", State.MODES));
        }
        store.update(s -> s.withMode(wanted));
        service(false).running().ifPresent(r -> {
            try (CoreApi api = new CoreApi(r.endpoint())) {
                api.mode(wanted);
            }
        });
        out.line("Mode: " + wanted);
        return 0;
    }

    /** Looks for an id, a whole name, and then a part of a name. */
    static Server find(State state, String wanted) {
        List<Server> all = state.active().stream().filter(s -> !s.helper()).toList();
        String lower = wanted.toLowerCase(Locale.ROOT);
        List<List<Server>> tries = List.of(all.stream().filter(s -> s.id().equals(wanted)).toList(),
                all.stream().filter(s -> s.name().equals(wanted)).toList(),
                all.stream().filter(s -> s.name().equalsIgnoreCase(wanted)).toList(),
                all.stream().filter(s -> s.name().toLowerCase(Locale.ROOT).contains(lower)).toList());
        for (List<Server> found : tries) {
            if (found.size() == 1) {
                return found.getFirst();
            }
            if (found.size() > 1) {
                throw new Failure("\"" + Text.name(wanted) + "\" fits " + found.size() + " servers; use an id:\n"
                        + found.stream().limit(10).map(s -> "  " + s.id() + "  " + s.name())
                                .collect(Collectors.joining("\n")) + (found.size() > 10 ? "\n  ..." : ""));
            }
        }
        throw new Failure("no server is called \"" + Text.name(wanted) + "\"; see: chiddify list");
    }

    // Servers

    private int list(Arguments arguments) {
        arguments.none();
        State state = store.read();
        List<Profile> profiles = arguments.has("--profile") ? List.of(profile(state, arguments.value("--profile")))
                : state.profiles().stream().filter(Profile::enabled).toList();
        List<List<String>> rows = new ArrayList<>();
        List<Object> json = new ArrayList<>();
        for (Profile profile : profiles) {
            for (Server s : profile.visible()) {
                boolean selected = s.id().equals(state.selected());
                rows.add(List.of(selected ? "*" : "", s.name(), s.type(), s.transport(), profile.name(), s.id()));
                json.add(describe(s, profile, selected));
            }
        }
        if (arguments.has(JSON)) {
            out.json(json);
        } else if (rows.isEmpty()) {
            out.note("No servers yet. Add some with: chiddify add LINK");
        } else {
            out.table(rows);
        }
        return 0;
    }

    private static Map<String, Object> describe(Server s, Profile profile, boolean selected) {
        return Json.object("id", s.id(), "name", s.name(), "type", s.type(), "transport", s.transport(), "host", s.host(),
                "port", s.port(), "profile", profile.name(), "favourite", s.favourite(), "selected", selected);
    }

    private int test(Arguments arguments) {
        String wanted = arguments.one(null);
        if (wanted != null && arguments.has("--all")) {
            throw arguments.usage("give a name or --all, not both");
        }
        State state = store.read();
        List<Server> servers;
        if (wanted != null) {
            servers = List.of(find(state, wanted));
        } else if (arguments.has("--all") || state.selected().equals(State.AUTO)) {
            servers = state.active().stream().filter(s -> !s.helper()).toList();
        } else {
            servers = List.of(find(state, state.selected()));
        }
        Map<String, OptionalLong> delays = new HashMap<>();
        new Tester(binary(), paths).test(servers, state, settings(), service(false).running(), (server, delay) -> {
            delays.put(server.id(), delay);
            out.progress(delays.size(), servers.size());
        });
        List<Server> sorted = servers.stream()
                .sorted(Comparator.comparingLong(s -> delays.get(s.id()).orElse(Long.MAX_VALUE))).toList();
        if (arguments.has(JSON)) {
            out.json(sorted.stream().map(s -> Json.object("id", s.id(), "name", s.name(), "delay_ms",
                    delays.get(s.id()).isPresent() ? (Object) delays.get(s.id()).getAsLong() : null)).toList());
        } else {
            out.table(sorted.stream().map(s -> List.of(delays.get(s.id()).isPresent()
                    ? delays.get(s.id()).getAsLong() + " ms" : "no answer", s.name(), s.type())).toList());
        }
        return delays.values().stream().anyMatch(OptionalLong::isPresent) ? 0 : Failure.GENERAL;
    }

    // Importing

    private int add(Arguments arguments) {
        String what = arguments.one("a link, a file, or - for standard input");
        Input input = InputReader.read(content(what));
        String name = arguments.has("--name") ? Text.name(arguments.value("--name")) : null;
        if (name != null && name.isEmpty()) {
            throw arguments.usage("the name is empty");
        }
        return switch (input) {
            case Input.Subscription s -> addSubscription(arguments, s, name != null ? name : s.name());
            case Input.Entries e -> {
                if (arguments.has("--user-agent")) {
                    throw arguments.usage("--user-agent is only for subscriptions");
                }
                yield addServers(arguments, e, name);
            }
        };
    }

    private String content(String what) {
        try {
            if (what.equals("-")) {
                return text(in);
            }
            if (!what.contains("://") && what.length() < 4096 && what.indexOf('\n') < 0) {
                Path file = Path.of(what);
                if (Files.isRegularFile(file)) {
                    try (InputStream stream = Files.newInputStream(file)) {
                        return text(stream);
                    }
                }
                if (what.contains("/") || what.matches("(?i).*\\.(txt|ya?ml|json|conf)")) {
                    if (Text.base64(what).isEmpty()) {
                        throw new Failure("there is no file " + Text.name(what));
                    }
                }
            }
            return what;
        } catch (InvalidPathException e) {
            return what;
        } catch (IOException e) {
            throw new Failure("cannot read " + Text.name(what) + ": " + e.getMessage());
        }
    }

    private static String text(InputStream stream) throws IOException {
        byte[] bytes = stream.readNBytes(LARGEST + 1);
        if (bytes.length > LARGEST) {
            throw new Failure("this is too large to be a list of servers");
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private int addSubscription(Arguments arguments, Input.Subscription subscription, String name) {
        Optional<Profile> known = store.read().profiles().stream()
                .filter(p -> subscription.url().equals(p.url())).findFirst();
        if (known.isPresent()) {
            out.note("You already have this subscription as \"" + known.get().name() + "\". Updating it.");
            return update(List.of(known.get()), arguments.has(JSON));
        }
        byte[] random = new byte[6];
        new SecureRandom().nextBytes(random);
        Updater updater = new Updater(new Fetcher(), importer());
        Profile created = updater.create("p" + HexFormat.of().formatHex(random), subscription.url(), name,
                arguments.value("--user-agent"), proxy());
        Profile saved = unique(created);
        store.update(s -> s.withProfile(saved));
        report(arguments, saved, saved.visible().size(), saved.rejected());
        return 0;
    }

    /** Commands find profiles by name, so two never share one. */
    private Profile unique(Profile p) {
        Set<String> taken = new HashSet<>(Set.of(LOCAL, LOCAL_NAME.toLowerCase(Locale.ROOT)));
        store.read().profiles().forEach(o -> taken.addAll(List.of(o.id(), o.name().toLowerCase(Locale.ROOT))));
        String name = p.name();
        for (int i = 2; taken.contains(name.toLowerCase(Locale.ROOT)); i++) {
            name = p.name() + " (" + i + ")";
        }
        return new Profile(p.id(), name, p.url(), p.userAgent(), p.intervalHours(), p.enabled(), p.servers(), p.rejected(),
                p.usage(), p.supportUrl(), p.webPage(), p.updated(), p.checked(), p.problem());
    }

    private int addServers(Arguments arguments, Input.Entries entries, String name) {
        ImportResult result = importer().read(entries, LOCAL, false);
        List<Server> fresh = new ArrayList<>(result.servers());
        if (name != null) {
            if (result.usable() != 1) {
                throw arguments.usage("--name needs exactly one server");
            }
            fresh.replaceAll(s -> s.helper() ? s
                    : new Server(s.id(), name, s.endpoint(), s.outbound(), s.detour(), false, s.favourite()));
        }
        long[] added = {0};
        State state = store.update(s -> {
            Profile old = s.profiles().stream().filter(p -> p.id().equals(LOCAL)).findFirst().orElse(new Profile(LOCAL,
                    LOCAL_NAME, null, null, 0, true, List.of(), List.of(), null, null, null, 0, 0, null));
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
        if (result.usable() == 0) {
            rejected(result.rejected());
            throw new Failure("nothing was added");
        }
        if (added[0] < result.usable()) {
            out.note((result.usable() - added[0]) + " already there.");
        }
        report(arguments, state.profiles().stream().filter(p -> p.id().equals(LOCAL)).findFirst().orElseThrow(), added[0],
                result.rejected());
        return 0;
    }

    private void report(Arguments arguments, Profile profile, long added, List<Rejected> rejected) {
        if (arguments.has(JSON)) {
            out.json(Json.object("profile", profile.name(), "added", added, "rejected",
                    rejected.stream().map(Rejected::toJson).toList()));
        } else {
            out.line("Added " + count(added, "server") + " to \"" + profile.name() + "\".");
            rejected(rejected);
        }
        if (added > 0) {
            waiting();
        }
    }

    private void rejected(List<Rejected> rejected) {
        if (!rejected.isEmpty()) {
            out.note(out.paint(Out.WARNING, count(rejected.size(), "entry", "entries") + " left out:"));
            rejected.stream().limit(20).forEach(r -> out.note("  " + r.entry() + ": " + r.reason()));
            if (rejected.size() > 20) {
                out.note("  and " + (rejected.size() - 20) + " more");
            }
        }
    }

    private void waiting() {
        if (running().isPresent()) {
            out.note("The connection still uses the old list. To use the new one: chiddify restart");
        }
    }

    private static String count(long n, String one) {
        return count(n, one, one + "s");
    }

    private static String count(long n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }

    /** Importing also works where there is no systemd session. */
    private Optional<Running> running() {
        try {
            return service(false).running();
        } catch (Failure e) {
            return Optional.empty();
        }
    }

    private InetSocketAddress proxy() {
        return running().map(Running::proxy).orElse(null);
    }

    // Subscriptions

    private int sub(List<String> rest) {
        if (rest.isEmpty()) {
            throw new Failure(Failure.USAGE, "sub: tell it list, update, remove, enable or disable; see: chiddify --help");
        }
        String action = rest.getFirst();
        List<String> more = rest.subList(1, rest.size());
        String command = "sub " + Text.name(action);
        switch (action) {
            case "list" -> {
                Arguments arguments = new Arguments(command, more, Set.of(JSON), Set.of());
                arguments.none();
                return profiles(arguments.has(JSON));
            }
            case "update" -> {
                Arguments arguments = new Arguments(command, more, Set.of(JSON, "--due"), Set.of());
                String name = arguments.one(null);
                State state = store.read();
                long now = Instant.now().getEpochSecond();
                List<Profile> chosen = name != null ? List.of(profile(state, name))
                        : state.profiles().stream().filter(Profile::subscription).filter(Profile::enabled)
                                .filter(p -> !arguments.has("--due") || (p.intervalHours() > 0
                                        && now - p.checked() >= p.intervalHours() * 3600)).toList();
                if (name != null && !chosen.getFirst().subscription()) {
                    throw new Failure("\"" + chosen.getFirst().name() + "\" is not a subscription");
                }
                return update(chosen, arguments.has(JSON));
            }
            case "remove", "enable", "disable" -> {
                Arguments arguments = new Arguments(command, more, Set.of(), Set.of());
                Profile profile = profile(store.read(), arguments.one("which one"));
                store.update(s -> action.equals("remove") ? s.withoutProfile(profile.id())
                        : s.profiles().stream().filter(p -> p.id().equals(profile.id())).findFirst()
                                .map(p -> s.withProfile(p.withEnabled(action.equals("enable")))).orElse(s));
                out.line((action.equals("remove") ? "Removed" : action.equals("enable") ? "Enabled" : "Disabled") + " \""
                        + profile.name() + "\".");
                waiting();
                return 0;
            }
            default -> throw new Failure(Failure.USAGE, "sub: unknown \"" + Text.name(action) + "\"; see: chiddify --help");
        }
    }

    private static Profile profile(State state, String wanted) {
        // Names come from providers, so one that looks like an id must not hide another profile.
        List<Predicate<Profile>> tries = List.of(p -> p.name().equals(wanted), p -> p.id().equals(wanted),
                p -> p.name().equalsIgnoreCase(wanted));
        for (Predicate<Profile> fits : tries) {
            List<Profile> found = state.profiles().stream().filter(fits).toList();
            if (found.size() == 1) {
                return found.getFirst();
            }
            if (found.size() > 1) {
                throw new Failure("\"" + Text.name(wanted) + "\" fits " + found.size()
                        + " profiles; write the name as in: chiddify sub list");
            }
        }
        throw new Failure("no profile is called \"" + Text.name(wanted) + "\"; see: chiddify sub list");
    }

    private int update(List<Profile> profiles, boolean json) {
        Updater updater = profiles.isEmpty() ? null : new Updater(new Fetcher(), importer());
        InetSocketAddress via = profiles.isEmpty() ? null : proxy();
        List<Object> results = new ArrayList<>();
        boolean failed = false;
        boolean changed = false;
        for (Profile old : profiles) {
            Profile fresh = updater.update(old, via);
            // It may have been removed while the download ran.
            store.update(s -> s.profiles().stream().anyMatch(p -> p.id().equals(fresh.id())) ? Updater.merge(s, fresh) : s);
            Set<String> before = old.visible().stream().map(Server::id).collect(Collectors.toSet());
            Set<String> after = fresh.visible().stream().map(Server::id).collect(Collectors.toSet());
            long added = after.stream().filter(id -> !before.contains(id)).count();
            long removed = before.stream().filter(id -> !after.contains(id)).count();
            failed |= fresh.problem() != null;
            changed |= added + removed > 0;
            results.add(Json.object("profile", old.name(), "problem", fresh.problem(), "servers", (long) after.size(),
                    "added", added, "removed", removed, "rejected", fresh.rejected().stream().map(Rejected::toJson).toList()));
            if (!json) {
                if (fresh.problem() != null) {
                    out.note(out.paint(Out.ERROR, "\"" + old.name() + "\" was not updated: ") + fresh.problem()
                            + ". Its old servers stay.");
                } else {
                    out.line("\"" + old.name() + "\": " + count(after.size(), "server") + ", " + added + " new, " + removed
                            + " gone.");
                    rejected(fresh.rejected());
                }
            }
        }
        if (json) {
            out.json(results);
        } else if (profiles.isEmpty()) {
            out.line("Nothing to update.");
        }
        if (changed) {
            waiting();
        }
        return failed ? Failure.GENERAL : 0;
    }

    private int profiles(boolean json) {
        List<Profile> all = store.read().profiles();
        if (json) {
            out.json(all.stream().map(p -> Json.object("id", p.id(), "name", p.name(), "subscription", p.subscription(),
                    "enabled", p.enabled(), "servers", (long) p.visible().size(), "rejected", (long) p.rejected().size(),
                    "usage", p.usage() == null ? null : p.usage().toJson(), "updated", p.updated(), "interval_hours",
                    p.intervalHours(), "problem", p.problem())).toList());
            return 0;
        }
        if (all.isEmpty()) {
            out.note("No profiles yet. Add one with: chiddify add LINK");
        }
        out.table(all.stream().map(p -> List.of(p.name(), count(p.visible().size(), "server"), p.enabled() ? "" : "disabled",
                usage(p.usage()), p.problem() == null ? p.subscription() ? "updated " + day(p.updated()) : ""
                        : "last update failed")).toList());
        return 0;
    }

    private static String usage(Usage usage) {
        if (usage == null) {
            return "";
        }
        String text = usage.total() > 0 ? Out.bytes(usage.used()) + " of " + Out.bytes(usage.total())
                : Out.bytes(usage.used()) + " used";
        return usage.expire() > 0 ? text + ", until " + day(usage.expire()) : text;
    }

    private static String day(long seconds) {
        return DateTimeFormatter.ISO_LOCAL_DATE.format(Instant.ofEpochSecond(Math.min(seconds, 253_402_300_000L))
                .atZone(ZoneId.systemDefault()));
    }

    // Help for people and scripts

    private int logs(Arguments arguments) {
        arguments.none();
        try {
            Process journal = new ProcessBuilder(service(false).logCommand(arguments.has("-f"), 200))
                    .redirectError(ProcessBuilder.Redirect.INHERIT).start();
            Runtime.getRuntime().addShutdownHook(new Thread(journal::destroy));
            // Servers can put any text into the core's messages.
            try (BufferedReader lines = journal.inputReader(StandardCharsets.UTF_8)) {
                for (String line; (line = lines.readLine()) != null;) {
                    out.line(Text.clean(line.replaceAll("\u001b\\[[0-9;]*m", "")));
                }
            }
            return journal.waitFor() == 0 ? 0 : Failure.GENERAL;
        } catch (IOException e) {
            throw new Failure("cannot run journalctl: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Failure.GENERAL;
        }
    }

    private int variables(Arguments arguments) {
        arguments.none();
        String address = "127.0.0.1:" + connected().proxyPort();
        for (String name : List.of("http_proxy", "https_proxy", "HTTP_PROXY", "HTTPS_PROXY")) {
            out.line("export " + name + "=http://" + address);
        }
        out.line("export all_proxy=socks5h://" + address);
        out.line("export ALL_PROXY=socks5h://" + address);
        out.line("export no_proxy=localhost,127.0.0.1,::1");
        out.line("export NO_PROXY=localhost,127.0.0.1,::1");
        return 0;
    }

    private record Check(String name, boolean fine, String detail) {}

    private int doctor(Arguments arguments) {
        arguments.none();
        List<Check> checks = new ArrayList<>();
        checks.add(check("Core", () -> coreVersion(binary())));
        checks.add(check("Settings", () -> {
            settings();
            return Files.exists(paths.settingsFile()) ? paths.settingsFile().toString() : "defaults";
        }));
        checks.add(check("Servers", () -> count(store.read().active().stream().filter(s -> !s.helper()).count(), "server")));
        checks.add(check("Systemd", () -> service(false).running().isPresent() ? "user session, connected"
                : "user session, not connected"));
        checks.add(check("Logout", () -> Files.exists(Path.of("/var/lib/systemd/linger",
                env.getOrDefault("USER", System.getProperty("user.name")))) ? "the connection stays after logout"
                        : "the connection ends when your last session ends"));
        boolean fine = checks.stream().allMatch(Check::fine);
        if (arguments.has(JSON)) {
            out.json(checks.stream().map(c -> Json.object("name", c.name(), "ok", c.fine(), "detail", c.detail())).toList());
        } else {
            for (Check c : checks) {
                out.line(out.paint(c.fine() ? Out.SUCCESS : Out.ERROR, c.fine() ? "ok       " : "problem  ")
                        + Text.fit(c.name(), 10) + c.detail());
            }
        }
        return fine ? 0 : Failure.GENERAL;
    }

    private static Check check(String name, java.util.function.Supplier<String> look) {
        try {
            return new Check(name, true, look.get());
        } catch (Failure e) {
            return new Check(name, false, e.getMessage());
        }
    }

    /** Only the core that this chiddify was tested with is fine. */
    private static String coreVersion(Path binary) {
        try (InputStream in = Files.newInputStream(binary)) {
            if (!Checksum.copy(in, OutputStream.nullOutputStream(), Long.MAX_VALUE).equals(Version.CORE_SHA256)) {
                throw new Failure(binary + " is not the hiddify-core " + Version.CORE + " that this chiddify was tested with");
            }
            return "hiddify-core " + Version.CORE + " in " + binary.getParent();
        } catch (IOException e) {
            throw new Failure("cannot read " + binary + ": " + e.getMessage());
        }
    }
}
