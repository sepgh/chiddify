package io.github.sepgh.chiddify.store;

import java.nio.file.Path;
import java.util.Map;

/** Where chiddify keeps its files, by the XDG base directory rules. */
public record Paths(Path config, Path state, Path cache, Path runtime) {

    public static Paths of(Map<String, String> env) {
        Path home = Path.of(env.getOrDefault("HOME", System.getProperty("user.home")));
        Path state = base(env, "XDG_STATE_HOME", home.resolve(".local/state"));
        return new Paths(
                base(env, "XDG_CONFIG_HOME", home.resolve(".config")),
                state,
                base(env, "XDG_CACHE_HOME", home.resolve(".cache")),
                base(env, "XDG_RUNTIME_DIR", state.resolve("run")));
    }

    private static Path base(Map<String, String> env, String name, Path otherwise) {
        String value = env.get(name);
        // The specification says that a relative path must be ignored.
        Path base = value == null || !value.startsWith("/") ? otherwise : Path.of(value);
        return base.resolve("chiddify");
    }

    public Path settingsFile() {
        return config.resolve("settings.conf");
    }

    public Path rulesFile() {
        return config.resolve("rules.conf");
    }

    public Path stateFile() {
        return state.resolve("state.json");
    }

    /** Where a new version of chiddify is downloaded to. */
    public Path updates() {
        return cache.resolve("update");
    }

    /** What the last look for a new version of chiddify found. */
    public Path newsFile() {
        return state.resolve("news.json");
    }

    /** The desktop's proxy setting from before chiddify changed it. There while it is changed. */
    public Path systemProxyFile() {
        return state.resolve("system-proxy.json");
    }

    public Path lockFile() {
        return state.resolve("lock");
    }

    /** The ready-made lists that rules use. */
    public Path lists() {
        return state.resolve("lists");
    }

    /** The running core's own directory: its config, cache and API address. */
    public Path core() {
        return state.resolve("core");
    }
}
