package io.github.sepgh.chiddify.sub;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.Text;
import io.github.sepgh.chiddify.Version;
import io.github.sepgh.chiddify.importer.ImportResult;
import io.github.sepgh.chiddify.importer.Importer;
import io.github.sepgh.chiddify.importer.Input;
import io.github.sepgh.chiddify.importer.InputReader;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.model.Profile;
import io.github.sepgh.chiddify.model.Server;
import io.github.sepgh.chiddify.model.State;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Downloads subscriptions and fits the new servers into what the user already has. */
public final class Updater {
    public static final String USER_AGENT = "chiddify/" + Version.CURRENT;
    /** Some panels only answer apps they know. These are asked for when our own name gets little. */
    private static final List<String> OTHER_AGENTS = List.of("Happ/3.6.0", "mihomo/1.19.12", "v2rayNG/1.10.16");
    private static final int ENOUGH = 3;
    private static final long DEFAULT_HOURS = 12;

    private final Fetcher fetcher;
    private final Importer importer;

    public Updater(Fetcher fetcher, Importer importer) {
        this.fetcher = fetcher;
        this.importer = importer;
    }

    private record Answer(ImportResult result, SubscriptionInfo info) {}

    /** Downloads a subscription for the first time. A failure is thrown, because there is nothing to keep. */
    public Profile create(String id, String url, String name, String userAgent, InetSocketAddress via) {
        Profile empty = new Profile(id, "", url, userAgent, DEFAULT_HOURS, true, List.of(), List.of(), null, null, null,
                0, 0, null);
        Profile created = download(empty, via);
        String title = name != null ? name : created.name().isEmpty() ? hostOf(url) : created.name();
        return new Profile(id, title, url, userAgent, created.intervalHours(), true, created.servers(),
                created.rejected(), created.usage(), created.supportUrl(), created.webPage(), created.updated(),
                created.checked(), null);
    }

    /** The profile with new servers, or with its old ones and the problem that kept them. */
    public Profile update(Profile old, InetSocketAddress via) {
        try {
            Profile fresh = download(old, via);
            return new Profile(old.id(), old.name(), old.url(), old.userAgent(), fresh.intervalHours(), old.enabled(),
                    fresh.servers(), fresh.rejected(), fresh.usage(), fresh.supportUrl(), fresh.webPage(),
                    fresh.updated(), fresh.checked(), null);
        } catch (Failure e) {
            return old.withProblem(e.getMessage(), now());
        }
    }

    private Profile download(Profile profile, InetSocketAddress via) {
        Failure first = null;
        Answer best = null;
        List<String> agents = new ArrayList<>();
        agents.add(profile.userAgent() == null ? USER_AGENT : profile.userAgent());
        if (profile.userAgent() == null) {
            agents.addAll(OTHER_AGENTS);
        }
        for (String agent : agents) {
            try {
                Answer answer = ask(profile, agent, via);
                if (best == null || answer.result().usable() > best.result().usable()) {
                    best = answer;
                }
                if (best.result().usable() >= ENOUGH) {
                    break;
                }
            } catch (Failure e) {
                first = first == null ? e : first;
                if (e instanceof Unreachable) {
                    break;
                }
            }
        }
        if (best == null || best.result().usable() == 0) {
            if (best != null) {
                throw new Failure(best.result().rejected().isEmpty() ? "the subscription holds no servers"
                        : "the subscription holds no usable servers; the first problem: "
                                + best.result().rejected().getFirst().reason());
            }
            throw first;
        }
        SubscriptionInfo info = best.info();
        long hours = info.intervalHours() > 0 ? info.intervalHours() : profile.intervalHours();
        return new Profile(profile.id(), info.title() == null ? "" : info.title(), profile.url(), profile.userAgent(),
                hours, profile.enabled(), best.result().servers(), best.result().rejected(), info.usage(),
                info.supportUrl(), info.webPage(), now(), now(), null);
    }

    /** Another user agent would not help. */
    private static final class Unreachable extends Failure {
        private static final long serialVersionUID = 1L;

        Unreachable(String message) {
            super(message);
        }
    }

    private Answer ask(Profile profile, String agent, InetSocketAddress via) {
        Fetcher.Reply reply;
        try {
            reply = get(profile.url(), agent, via);
        } catch (IOException e) {
            String message = e.getMessage() == null ? "the download failed" : e.getMessage();
            throw message.contains("answered with error") ? new Failure(message) : new Unreachable(message);
        }
        String start = reply.body().stripLeading().toLowerCase(java.util.Locale.ROOT);
        if (start.startsWith("<!doctype html") || start.startsWith("<html")) {
            throw new Failure("the provider sent a web page, not a subscription");
        }
        if (start.isEmpty()) {
            throw new Failure("the provider sent an empty answer");
        }
        Input input = InputReader.read(reply.body());
        if (!(input instanceof Input.Entries entries)) {
            throw new Failure("the subscription only points to another address");
        }
        return new Answer(importer.read(entries, profile.id(), true), SubscriptionInfo.read(reply.headers(), reply.body()));
    }

    /** Through the proxy when there is one, and directly when that fails. */
    private Fetcher.Reply get(String url, String agent, InetSocketAddress via) throws IOException {
        if (via != null) {
            try {
                return fetcher.fetch(url, agent, via);
            } catch (IOException e) {
                // The direct attempt below reports its own problem.
            }
        }
        return fetcher.fetch(url, agent, null);
    }

    private static String hostOf(String url) {
        try {
            String host = URI.create(url).getHost();
            return host == null ? "Subscription" : Text.name(host);
        } catch (IllegalArgumentException e) {
            return "Subscription";
        }
    }

    private static long now() {
        return Instant.now().getEpochSecond();
    }

    /** Puts an updated profile into the state, and lets the selection and favourites follow their servers. */
    public static State merge(State state, Profile downloaded) {
        Profile old = state.profiles().stream().filter(p -> p.id().equals(downloaded.id())).findFirst().orElse(null);
        if (old == null) {
            return state.withProfile(downloaded);
        }
        if (downloaded.problem() != null) {
            return state.withProfile(old.withProblem(downloaded.problem(), downloaded.checked()));
        }
        // The user may have changed the profile while the download ran.
        Profile fresh = new Profile(old.id(), old.name(), old.url(), old.userAgent(), downloaded.intervalHours(),
                old.enabled(), downloaded.servers(), downloaded.rejected(), downloaded.usage(), downloaded.supportUrl(),
                downloaded.webPage(), downloaded.updated(), downloaded.checked(), null);
        List<Server> servers = new ArrayList<>(fresh.servers());
        String selected = state.selected();
        for (Server before : old.servers()) {
            boolean chosen = before.id().equals(state.selected());
            if (!chosen && !before.favourite()) {
                continue;
            }
            int now = find(before, old.servers(), servers);
            if (now >= 0) {
                if (before.favourite()) {
                    servers.set(now, servers.get(now).withFavourite(true));
                }
                if (chosen) {
                    selected = servers.get(now).id();
                }
            }
        }
        State merged = state.withProfile(fresh.withServers(List.copyOf(servers)));
        return selected.equals(state.selected()) ? merged : merged.withSelected(selected);
    }

    private static int find(Server wanted, List<Server> before, List<Server> now) {
        for (Function<Server, String> key : List.<Function<Server, String>>of(Server::id, Updater::account, Server::name)) {
            String value = key.apply(wanted);
            if (before.stream().filter(s -> key.apply(s).equals(value)).count() != 1) {
                continue;
            }
            List<Server> matches = now.stream().filter(s -> key.apply(s).equals(value)).toList();
            if (matches.size() == 1) {
                return now.indexOf(matches.getFirst());
            }
        }
        return -1;
    }

    private static String account(Server s) {
        return s.type() + "\n" + s.host() + "\n" + s.port() + "\n" + Json.string(s.outbound(), "uuid", "") + "\n"
                + Json.string(s.outbound(), "password", "");
    }
}
