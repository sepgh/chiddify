package io.github.sepgh.chiddify.app;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.Text;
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
import io.github.sepgh.chiddify.model.Profile;
import io.github.sepgh.chiddify.model.Rejected;
import io.github.sepgh.chiddify.model.Server;
import io.github.sepgh.chiddify.model.State;
import io.github.sepgh.chiddify.store.Paths;
import io.github.sepgh.chiddify.store.Rules;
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
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * Everything chiddify can do, without a word of output: the commands print the results and the interface draws them.
 * A problem that the user can understand is a {@link Failure}.
 */
public class Actions {
    /** The profile of servers that were added one by one. */
    public static final String LOCAL = "local";
    public static final String LOCAL_NAME = "My servers";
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
        return new CoreService(toStart ? binary() : null, paths, env.getOrDefault("CHIDDIFY_UNIT", "chiddify"));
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
        State state = state();
        Settings settings = settings();
        return Optional.ofNullable(service.exclusively(() -> service.running().isPresent() ? null
                : service.start(state, settings)));
    }

    /** @return whether there was a connection */
    public boolean down() {
        CoreService service = service(false);
        return service.exclusively(() -> {
            boolean exists = service.exists();
            service.stop();
            return exists;
        });
    }

    /** @return the state that the new connection uses */
    public State restart() {
        CoreService service = service(true);
        State state = state();
        Settings settings = settings();
        service.exclusively(() -> {
            service.stop();
            return service.start(state, settings);
        });
        return state;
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
                .filter(p -> !onlyDue || (p.intervalHours() > 0 && now - p.checked() >= p.intervalHours() * 3600)).toList();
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

    /** Deletes a server that was added by hand. The next update would bring back one of a subscription. */
    public void delete(Server server) {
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
