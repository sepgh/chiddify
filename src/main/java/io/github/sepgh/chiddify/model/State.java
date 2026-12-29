package io.github.sepgh.chiddify.model;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.json.Json;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Everything chiddify remembers.
 *
 * @param selected a server's id or {@link #AUTO}
 * @param systemProxy whether the desktop sends its programs to the proxy while there is a connection
 * @param tun whether connections take the traffic of every program. Only true after somebody confirmed that it works.
 */
public record State(List<Profile> profiles, String selected, String mode, boolean tun, boolean systemProxy) {
    public static final String AUTO = "auto";
    public static final List<String> MODES = List.of("rule", "global", "direct");
    private static final long FORMAT = 1;

    public static State empty() {
        return new State(List.of(), AUTO, "rule", false, false);
    }

    /** The servers the core gets: those of every enabled profile. */
    public List<Server> active() {
        return profiles.stream().filter(Profile::enabled).flatMap(p -> p.servers().stream()).toList();
    }

    public Optional<Server> server(String id) {
        return active().stream().filter(s -> s.id().equals(id)).findFirst();
    }

    /** Replaces the profile with the same id, or adds it at the end. */
    public State withProfile(Profile profile) {
        List<Profile> changed = new ArrayList<>(profiles);
        for (int i = 0; i < changed.size(); i++) {
            if (changed.get(i).id().equals(profile.id())) {
                changed.set(i, profile);
                return new State(List.copyOf(changed), selected, mode, tun, systemProxy).repaired();
            }
        }
        changed.add(profile);
        return new State(List.copyOf(changed), selected, mode, tun, systemProxy).repaired();
    }

    public State withoutProfile(String id) {
        return new State(profiles.stream().filter(p -> !p.id().equals(id)).toList(), selected, mode, tun, systemProxy).repaired();
    }

    /** Moves a profile up (-1) or down (1) in the list, when there is room. */
    public State withMoved(String id, int by) {
        List<Profile> changed = new ArrayList<>(profiles);
        int from = 0;
        while (from < changed.size() && !changed.get(from).id().equals(id)) {
            from++;
        }
        int to = from + by;
        if (from == changed.size() || to < 0 || to >= changed.size()) {
            return this;
        }
        changed.add(to, changed.remove(from));
        return new State(List.copyOf(changed), selected, mode, tun, systemProxy);
    }

    public State withServer(String id, UnaryOperator<Server> change) {
        return new State(profiles.stream().map(p -> p.servers().stream().noneMatch(s -> s.id().equals(id)) ? p
                : p.withServers(p.servers().stream().map(s -> s.id().equals(id) ? change.apply(s) : s).toList())).toList(),
                selected, mode, tun, systemProxy);
    }

    public State withSelected(String id) {
        return new State(profiles, id, mode, tun, systemProxy).repaired();
    }

    public State withMode(String value) {
        return new State(profiles, selected, value, tun, systemProxy);
    }

    public State withTun(boolean value) {
        return new State(profiles, selected, mode, value, systemProxy);
    }

    public State withSystemProxy(boolean value) {
        return new State(profiles, selected, mode, tun, value);
    }

    /** A selection that no longer exists becomes auto. */
    private State repaired() {
        return selected.equals(AUTO) || server(selected).isPresent() ? this : new State(profiles, AUTO, mode, tun, systemProxy);
    }

    public Map<String, Object> toJson() {
        return Json.object("format", FORMAT, "selected", selected, "mode", mode, "tun", tun,
                "system_proxy", systemProxy, "profiles",
                profiles.stream().map(Profile::toJson).toList());
    }

    public static State fromJson(Map<String, Object> json) {
        long format = Json.number(json, "format", 0);
        if (format > FORMAT) {
            throw new Failure("the saved data was written by a newer chiddify; update chiddify to use it");
        }
        String mode = Json.string(json, "mode", "rule");
        return new State(Json.maps(json, "profiles").stream().map(Profile::fromJson).toList(),
                Json.string(json, "selected", AUTO), MODES.contains(mode) ? mode : "rule",
                Json.bool(json, "tun", false), Json.bool(json, "system_proxy", false)).repaired();
    }
}
