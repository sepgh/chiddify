package io.github.sepgh.chiddify.cli;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.Text;
import io.github.sepgh.chiddify.Units;
import io.github.sepgh.chiddify.Version;
import io.github.sepgh.chiddify.app.Actions;
import io.github.sepgh.chiddify.app.Editor;
import io.github.sepgh.chiddify.core.CoreApi;
import io.github.sepgh.chiddify.core.CoreService.Running;
import io.github.sepgh.chiddify.core.SystemService;
import io.github.sepgh.chiddify.importer.Input;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.model.Profile;
import io.github.sepgh.chiddify.model.Rejected;
import io.github.sepgh.chiddify.model.Server;
import io.github.sepgh.chiddify.model.State;
import io.github.sepgh.chiddify.model.Usage;
import io.github.sepgh.chiddify.share.Qr;
import io.github.sepgh.chiddify.store.SafeFiles;
import io.github.sepgh.chiddify.store.Settings;
import io.github.sepgh.chiddify.update.Checksum;
import io.github.sepgh.chiddify.update.Installer;
import io.github.sepgh.chiddify.update.Release;
import io.github.sepgh.chiddify.update.ReleaseSite;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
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
    private static final String JSON = "--json";

    private final Map<String, String> env;
    private final Actions actions;
    private final InputStream in;
    private final Out out;

    Commands(Map<String, String> env, InputStream in, Out out) {
        this.env = env;
        this.actions = new Actions(env);
        this.in = in;
        this.out = out;
    }

    int run(String command, List<String> rest) {
        return switch (command) {
            case "up" -> up(new Arguments(command, rest, Set.of("--at-boot"), Set.of()));
            case "down" -> down(new Arguments(command, rest, Set.of(), Set.of()));
            case "restart" -> restart(new Arguments(command, rest, Set.of(), Set.of()));
            case "status" -> status(new Arguments(command, rest, Set.of(JSON), Set.of()));
            case "use" -> use(new Arguments(command, rest, Set.of(), Set.of()));
            case "mode" -> mode(new Arguments(command, rest, Set.of(), Set.of()));
            case "list" -> list(new Arguments(command, rest, Set.of(JSON), Set.of("--profile")));
            case "test" -> test(new Arguments(command, rest, Set.of(JSON, "--all"), Set.of()));
            case "add" -> add(new Arguments(command, rest, Set.of(JSON), Set.of("--name", "--user-agent")));
            case "share" -> share(new Arguments(command, rest, Set.of(JSON, "--qr"), Set.of()));
            case "edit" -> edit(new Arguments(command, rest, Set.of(), Set.of()));
            case "sub" -> sub(rest);
            case "logs" -> logs(new Arguments(command, rest, Set.of("-f"), Set.of()));
            case "env" -> variables(new Arguments(command, rest, Set.of(), Set.of()));
            case "update" -> updates().update(new Arguments(command, rest,
                    Set.of(JSON, "--check", "--rollback", "--yes"), Set.of()));
            case UpdateCommand.AS_ROOT -> updates().asRoot(rest);
            case "tun" -> {
                int code = new ServiceCommands(env, actions, in, out).tun(rest);
                if (actions.runningIfKnown().isPresent()) {
                    lists(false);
                }
                yield code;
            }
            case "system-proxy" -> systemProxy(new Arguments(command, rest, Set.of(), Set.of()));
            case "service" -> new ServiceCommands(env, actions, in, out).service(rest);
            case ServiceCommands.AS_ROOT -> new ServiceCommands(env, actions, in, out).asRoot(rest);
            case "background" -> background(new Arguments(command, rest, Set.of(), Set.of()));
            case "doctor" -> doctor(new Arguments(command, rest, Set.of(JSON), Set.of()));
            default -> throw new Failure(Failure.USAGE,
                    "unknown command \"" + Text.name(command) + "\"; see: chiddify --help");
        };
    }

    private UpdateCommand updates() {
        return new UpdateCommand(actions.paths(), in, out, this::site, new Installer(),
                () -> actions.runningIfKnown().isPresent());
    }

    private ReleaseSite site() {
        return new ReleaseSite(Version.UPDATE_URL, Version.UPDATE_KEYS, actions.proxy());
    }

    /** What the timer in the user's systemd session runs every hour. */
    private int background(Arguments arguments) {
        arguments.none();
        follow();
        Settings settings = actions.settings();
        if (settings.autoUpdate()) {
            // The profile remembers a problem, and the next hour tries again.
            update(Actions.subscriptions(actions.state(), true), false);
        }
        lists(true);
        if (settings.checkUpdates()) {
            try {
                actions.lookForNews(() -> site().newest().map(Release::version));
            } catch (Failure e) {
                out.note("No news: " + e.getMessage());
            }
        }
        return 0;
    }

    private void follow() {
        try {
            actions.followConnection();
        } catch (Failure e) {
            out.note("System proxy: " + e.getMessage());
        }
    }

    private int systemProxy(Arguments arguments) {
        switch (arguments.one("on or off")) {
            case "on" -> {
                boolean connected = actions.systemProxyOn();
                out.line(out.paint(Out.SUCCESS, "The system proxy is on.") + (connected
                        ? " Programs that follow the desktop's proxy setting use chiddify now."
                        : " The desktop's programs will use chiddify from the next connection on."));
            }
            case "off" -> {
                actions.systemProxyOff();
                out.line("The system proxy is off. The desktop has its own proxy setting back.");
            }
            // Not for people, so the help does not list it: systemd runs it at login.
            case "follow" -> follow();
            default -> throw arguments.usage("tell it on or off");
        }
        return 0;
    }

    private void systemProxyProblem() {
        actions.systemProxyProblem().ifPresent(p -> out.note(out.paint(Out.WARNING, "Careful: ") + p + "."));
    }

    /** Loads the lists that rules wait for. A connection works without them. */
    private void lists(boolean old) {
        try {
            if (!old && !actions.listsMissing()) {
                return;
            }
            int loaded = actions.loadLists(old);
            if (loaded > 0) {
                out.line("Loaded " + count(loaded, "rule list") + ".");
            }
        } catch (Failure e) {
            out.note(out.paint(Out.WARNING, "Careful: ") + e.getMessage() + ".");
        }
    }

    private Running connected() {
        return actions.running().orElseThrow(() -> new Failure(Failure.NOT_CONNECTED,
                "not connected; connect with: chiddify up"));
    }

    // Connection

    private int up(Arguments arguments) {
        arguments.none();
        if (arguments.has("--at-boot") && (!actions.settings().atBoot() || actions.state().active().isEmpty())) {
            out.line("Not connecting at boot; the settings do not ask for it.");
            return 0;
        }
        Optional<Running> running = actions.up();
        if (running.isEmpty()) {
            out.line("Already connected.");
            return 0;
        }
        out.line(out.paint(Out.SUCCESS, "Connected") + " through " + chosen(actions.state()) + ".");
        out.line("Proxy for HTTP and SOCKS5: 127.0.0.1:" + running.get().proxyPort());
        if (running.get().tun()) {
            out.line("TUN is on: the traffic of every program goes through chiddify.");
            new ServiceCommands(env, actions, in, out).namesProblem();
        }
        if (actions.state().systemProxy() && actions.systemProxyProblem().isEmpty()) {
            out.line("The system proxy is on: programs that follow the desktop's proxy setting use chiddify.");
        }
        systemProxyProblem();
        lists(false);
        return 0;
    }

    private int down(Arguments arguments) {
        arguments.none();
        out.line(actions.down() ? "Disconnected." : "Not connected.");
        systemProxyProblem();
        return 0;
    }

    private int restart(Arguments arguments) {
        arguments.none();
        out.line(out.paint(Out.SUCCESS, "Connected") + " through " + chosen(actions.restart()) + ".");
        new ServiceCommands(env, actions, in, out).namesProblem();
        systemProxyProblem();
        lists(false);
        return 0;
    }

    private static String chosen(State state) {
        return state.server(state.selected()).map(Server::name).orElse("the fastest server");
    }

    private int status(Arguments arguments) {
        arguments.none();
        State state = actions.state();
        Optional<Running> running = actions.running();
        if (running.isEmpty()) {
            if (arguments.has(JSON)) {
                out.json(Json.object("connected", false, "mode", state.mode(), "selected", selectedName(state)));
            } else {
                out.line("Not connected.");
                news();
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
                        name, "tun", core.tun(), "system_proxy", state.systemProxy(), "proxy", "127.0.0.1:" + core.proxyPort(), "uptime_seconds",
                        uptime, "upload_bytes", totals.up(), "download_bytes", totals.down(), "upload_speed", speed.up(),
                        "download_speed", speed.down(), "connections", (long) totals.connections()));
                return 0;
            }
            out.line(out.paint(Out.SUCCESS, "Connected") + " for " + Units.duration(uptime));
            out.field("Server", (name == null ? "not chosen yet" : name) + (state.selected().equals(State.AUTO) ? " (automatic)" : ""));
            out.field("Mode", state.mode());
            out.field("TUN", core.tun() ? "on, for every program" : "off");
            out.field("Proxy", "127.0.0.1:" + core.proxyPort() + " (HTTP and SOCKS5)"
                    + (state.systemProxy() ? ", also the system proxy" : ""));
            out.field("Speed", "down " + Units.bytes(speed.down()) + "/s, up " + Units.bytes(speed.up()) + "/s");
            out.field("Traffic", "down " + Units.bytes(totals.down()) + ", up " + Units.bytes(totals.up()));
            news();
            return 0;
        }
    }

    private void news() {
        actions.news().ifPresent(version -> out.note("chiddify " + version + " is available: chiddify update"));
    }

    private static String selectedName(State state) {
        return state.server(state.selected()).map(Server::name).orElse(State.AUTO);
    }

    private int use(Arguments arguments) {
        String wanted = arguments.one("which server, or \"auto\"");
        String id = wanted.equals(State.AUTO) ? State.AUTO : find(actions.state(), wanted).id();
        boolean connected = actions.use(id);
        out.line("Using " + chosen(actions.state()) + (connected ? "." : " at the next connection."));
        return 0;
    }

    private int mode(Arguments arguments) {
        String wanted = arguments.one("a mode: " + String.join(", ", State.MODES)).toLowerCase(Locale.ROOT);
        if (!State.MODES.contains(wanted)) {
            throw arguments.usage("the mode is one of " + String.join(", ", State.MODES));
        }
        actions.mode(wanted);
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
        State state = actions.state();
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

    /** The answer is only the link, so that scripts can use it. It works like a password. */
    private int share(Arguments arguments) {
        Server server = find(actions.state(), arguments.one("which server"));
        if (arguments.has(JSON)) {
            out.line(actions.json(server).strip());
            return 0;
        }
        Optional<String> link = actions.link(server);
        if (link.isEmpty()) {
            throw new Failure("no link can describe this server completely; this can: chiddify share --json");
        }
        if (arguments.has("--qr")) {
            Qr.lines(link.get()).orElseThrow(() -> new Failure("the link is too long for a QR code")).forEach(out::dots);
        } else {
            out.line(link.get());
        }
        return 0;
    }

    private int edit(Arguments arguments) {
        Server server = find(actions.state(), arguments.one("which server"));
        if (!out.terminal()) {
            throw new Failure("editing needs a terminal");
        }
        String before = actions.json(server);
        Path file = null;
        try {
            file = SafeFiles.temporary(actions.paths().runtime().resolve("edit"), before);
            while (true) {
                if (Editor.open(env, file) == Editor.MISSING) {
                    throw new Failure("there is no editor; set EDITOR to the one you want");
                }
                String after = Files.readString(file);
                if (after.strip().equals(before.strip())) {
                    out.line("Nothing was changed.");
                    return 0;
                }
                try {
                    Server fresh = actions.edited(server, after);
                    out.line("Saved \"" + fresh.name() + "\" in " + Actions.LOCAL_NAME + ".");
                    waiting();
                    return 0;
                } catch (Failure e) {
                    out.note(out.paint(Out.ERROR, "Not saved: ") + e.getMessage());
                    if (!out.agrees("Edit it again?", in)) {
                        return Failure.GENERAL;
                    }
                }
            }
        } catch (IOException e) {
            throw new Failure("cannot edit the server: " + e.getMessage());
        } finally {
            SafeFiles.delete(file);
        }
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
        State state = actions.state();
        List<Server> servers;
        if (wanted != null) {
            servers = List.of(find(state, wanted));
        } else if (arguments.has("--all") || state.selected().equals(State.AUTO)) {
            servers = state.active().stream().filter(s -> !s.helper()).toList();
        } else {
            servers = List.of(find(state, state.selected()));
        }
        Map<String, OptionalLong> delays = new HashMap<>();
        actions.test(servers, (server, delay) -> {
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
        Input input = Actions.read(content(what));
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
            return what.equals("-") ? Actions.text(in) : Actions.content(what);
        } catch (IOException e) {
            throw new Failure("cannot read standard input: " + e.getMessage());
        }
    }

    private int addSubscription(Arguments arguments, Input.Subscription subscription, String name) {
        Optional<Profile> known = actions.known(subscription);
        if (known.isPresent()) {
            out.note("You already have this subscription as \"" + known.get().name() + "\". Updating it.");
            return update(List.of(known.get()), arguments.has(JSON));
        }
        report(arguments, actions.add(subscription, name, arguments.value("--user-agent")));
        return 0;
    }

    private int addServers(Arguments arguments, Input.Entries entries, String name) {
        Actions.Added result = actions.add(entries, name);
        if (result.added() + result.known() == 0) {
            rejected(result.rejected());
            throw new Failure("nothing was added");
        }
        if (result.known() > 0) {
            out.note(result.known() + " already there.");
        }
        report(arguments, result);
        return 0;
    }

    private void report(Arguments arguments, Actions.Added result) {
        if (arguments.has(JSON)) {
            out.json(Json.object("profile", result.profile().name(), "added", result.added(), "rejected",
                    result.rejected().stream().map(Rejected::toJson).toList()));
        } else {
            out.line("Added " + count(result.added(), "server") + " to \"" + result.profile().name() + "\".");
            rejected(result.rejected());
        }
        if (result.added() > 0) {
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
        if (actions.runningIfKnown().isPresent()) {
            out.note("The connection still uses the old list. To use the new one: chiddify restart");
        }
    }

    private static String count(long n, String one) {
        return count(n, one, one + "s");
    }

    private static String count(long n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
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
                State state = actions.state();
                List<Profile> chosen = name != null ? List.of(profile(state, name))
                        : Actions.subscriptions(state, arguments.has("--due"));
                if (name != null && !chosen.getFirst().subscription()) {
                    throw new Failure("\"" + chosen.getFirst().name() + "\" is not a subscription");
                }
                return update(chosen, arguments.has(JSON));
            }
            case "remove", "enable", "disable" -> {
                Arguments arguments = new Arguments(command, more, Set.of(), Set.of());
                Profile profile = profile(actions.state(), arguments.one("which one"));
                if (action.equals("remove")) {
                    actions.remove(profile);
                } else {
                    actions.enable(profile, action.equals("enable"));
                }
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
        InetSocketAddress via = profiles.isEmpty() ? null : actions.proxy();
        List<Object> results = new ArrayList<>();
        boolean failed = false;
        boolean changed = false;
        for (Profile old : profiles) {
            Actions.Updated result = actions.update(old, via);
            Profile fresh = result.fresh();
            long added = result.added();
            long removed = result.removed();
            failed |= fresh.problem() != null;
            changed |= added + removed > 0;
            results.add(Json.object("profile", old.name(), "problem", fresh.problem(), "servers", (long) fresh.visible().size(),
                    "added", added, "removed", removed, "rejected", fresh.rejected().stream().map(Rejected::toJson).toList()));
            if (!json) {
                if (fresh.problem() != null) {
                    out.note(out.paint(Out.ERROR, "\"" + old.name() + "\" was not updated: ") + fresh.problem()
                            + ". Its old servers stay.");
                } else {
                    out.line("\"" + old.name() + "\": " + count(fresh.visible().size(), "server") + ", " + added + " new, " + removed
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
        List<Profile> all = actions.state().profiles();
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
        String text = usage.total() > 0 ? Units.bytes(usage.used()) + " of " + Units.bytes(usage.total())
                : Units.bytes(usage.used()) + " used";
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
            Process journal = new ProcessBuilder(actions.service(false).logCommand(arguments.has("-f"), 200))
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
        checks.add(check("Core", () -> coreVersion(actions.binary())));
        checks.add(check("Settings", () -> {
            actions.settings();
            Path file = actions.paths().settingsFile();
            return Files.exists(file) ? file.toString() : "defaults";
        }));
        checks.add(check("Servers", () -> count(actions.state().active().stream().filter(s -> !s.helper()).count(), "server")));
        boolean system = SystemService.installed(actions.paths());
        checks.add(check("Systemd", () -> (system ? "system service, " : "user session, ")
                + (actions.running().isPresent() ? "connected" : "not connected")));
        if (system) {
            checks.add(check("Service", () -> {
                if (new SystemService(System.getProperty("user.name"), actions.paths()).outdated()) {
                    throw new Failure("it belongs to another version of chiddify; run: chiddify service install");
                }
                return actions.settings().atBoot() ? "connects at boot" : "does not connect at boot";
            }));
        }
        checks.add(check("TUN", () -> {
            if (actions.state().tun() && !system) {
                throw new Failure("it is on, and its system service is gone; run: chiddify service install");
            }
            actions.namesProblem().ifPresent(p -> {
                throw new Failure(p);
            });
            List<String> others = Actions.otherTunnels();
            return (actions.state().tun() ? "on" : "off") + (others.isEmpty() ? "" : "; another program has a tunnel: "
                    + String.join(", ", others));
        }));
        checks.add(check("Proxy", () -> {
            actions.systemProxyProblem().ifPresent(p -> {
                throw new Failure(p);
            });
            return "the system proxy is " + (actions.state().systemProxy() ? "on" : "off");
        }));
        checks.add(check("Logout", () -> system || Files.exists(Path.of("/var/lib/systemd/linger",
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
