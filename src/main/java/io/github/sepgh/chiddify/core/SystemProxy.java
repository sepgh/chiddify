package io.github.sepgh.chiddify.core;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.json.JsonException;
import io.github.sepgh.chiddify.store.Paths;
import io.github.sepgh.chiddify.store.SafeFiles;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The desktop's own proxy setting, which browsers and most other graphical programs follow. There are two of them: the
 * one of GNOME, which Firefox and other desktops such as Sway use too, and the one of KDE. What was there before is
 * kept in a file until it is put back.
 */
public final class SystemProxy {
    private static final String HOST = "127.0.0.1";
    private static final String GNOME = "org.gnome.system.proxy";
    private static final List<String> LOCAL = List.of("localhost", "127.0.0.0/8", "::1");
    private static final List<String> PRIVATE =
            List.of("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16", "fc00::/7", "fe80::/10", "*.local");

    private final Map<String, String> env;
    private final Path file;

    /** @param env also says where the desktop's programs are, so that a test never changes a real desktop */
    public SystemProxy(Map<String, String> env, Paths paths) {
        this.env = env;
        this.file = paths.systemProxyFile();
    }

    /** One place that keeps a proxy setting. The keys and values are its own. */
    private interface Desktop {
        String name();

        Map<String, String> read();

        void write(Map<String, String> values);

        Map<String, String> with(int port, boolean bypassLan);

        /** Whether these values send programs to the proxy at this port. */
        boolean uses(Map<String, String> values, int port);

        /** The key and the value that mean "no proxy". */
        Map.Entry<String, String> off();
    }

    private final class Gnome implements Desktop {
        private final Path tool;

        Gnome(Path tool) {
            this.tool = tool;
        }

        @Override
        public String name() {
            return "gnome";
        }

        /** @return empty when this system does not know the setting */
        @Override
        public Map<String, String> read() {
            Map<String, String> values = new LinkedHashMap<>();
            for (String key : List.of(".http host", ".http port", ".http use-authentication", ".https host", ".https port",
                    ".socks host", ".socks port", " ignore-hosts", " mode")) {
                String[] parts = (GNOME + key).split(" ");
                Optional<String> value = run(tool.toString(), "get", parts[0], parts[1]);
                if (value.isEmpty()) {
                    return Map.of();
                }
                values.put(key, value.get());
            }
            return values;
        }

        @Override
        public void write(Map<String, String> values) {
            values.forEach((key, value) -> {
                String[] parts = (GNOME + key).split(" ");
                run(tool.toString(), "set", parts[0], parts[1], value);
            });
        }

        /** The mode is last, so that no program sees a proxy that is only half there. */
        @Override
        public Map<String, String> with(int port, boolean bypassLan) {
            Map<String, String> values = new LinkedHashMap<>();
            for (String kind : List.of(".http", ".https", ".socks")) {
                values.put(kind + " host", "'" + HOST + "'");
                values.put(kind + " port", String.valueOf(port));
            }
            values.put(".http use-authentication", "false");
            values.put(" ignore-hosts", "['" + String.join("', '", direct(bypassLan)) + "']");
            values.put(" mode", "'manual'");
            return values;
        }

        @Override
        public boolean uses(Map<String, String> values, int port) {
            return "'manual'".equals(values.get(" mode")) && List.of(".http", ".https", ".socks").stream().allMatch(kind ->
                    ("'" + HOST + "'").equals(values.get(kind + " host")) && String.valueOf(port).equals(values.get(kind + " port")));
        }

        @Override
        public Map.Entry<String, String> off() {
            return Map.entry(" mode", "'none'");
        }
    }

    private final class Kde implements Desktop {
        private final Path reader;
        private final Path writer;

        Kde(Path reader, Path writer) {
            this.reader = reader;
            this.writer = writer;
        }

        @Override
        public String name() {
            return "kde";
        }

        @Override
        public Map<String, String> read() {
            Map<String, String> values = new LinkedHashMap<>();
            for (String key : List.of("httpProxy", "httpsProxy", "socksProxy", "NoProxyFor", "ReversedException", "ProxyType")) {
                Optional<String> value = run(reader.toString(), "--file", "kioslaverc", "--group", "Proxy Settings", "--key", key);
                if (value.isEmpty()) {
                    return Map.of();
                }
                values.put(key, value.get());
            }
            return values;
        }

        @Override
        public void write(Map<String, String> values) {
            values.forEach((key, value) -> {
                List<String> command = new ArrayList<>(List.of(writer.toString(), "--file", "kioslaverc", "--group",
                        "Proxy Settings", "--key", key));
                // An empty value is a key that was not there.
                command.add(value.isEmpty() ? "--delete" : value);
                if (value.isEmpty()) {
                    command.add("");
                }
                run(command.toArray(String[]::new));
            });
            // Running programs read the file again.
            find("busctl").ifPresent(busctl -> run(busctl.toString(), "--user", "emit", "/KIO/Scheduler", "org.kde.KIO.Scheduler",
                    "reparseSlaveConfiguration", "s", ""));
        }

        @Override
        public Map<String, String> with(int port, boolean bypassLan) {
            Map<String, String> values = new LinkedHashMap<>();
            // KDE writes a space before the port.
            values.put("httpProxy", "http://" + HOST + " " + port);
            values.put("httpsProxy", "http://" + HOST + " " + port);
            values.put("socksProxy", "socks://" + HOST + " " + port);
            values.put("NoProxyFor", String.join(",", direct(bypassLan)));
            values.put("ReversedException", "false");
            values.put("ProxyType", "1");
            return values;
        }

        @Override
        public boolean uses(Map<String, String> values, int port) {
            Map<String, String> wanted = with(port, true);
            return List.of("httpProxy", "httpsProxy", "socksProxy", "ProxyType").stream()
                    .allMatch(key -> wanted.get(key).equals(values.get(key)));
        }

        @Override
        public Map.Entry<String, String> off() {
            return Map.entry("ProxyType", "0");
        }
    }

    /** @param before the values of each desktop, by its name */
    private record Saved(int port, Map<String, Map<String, String>> before) {}

    private static List<String> direct(boolean bypassLan) {
        List<String> all = new ArrayList<>(LOCAL);
        if (bypassLan) {
            all.addAll(PRIVATE);
        }
        return all;
    }

    private Map<Desktop, Map<String, String>> desktops() {
        List<Desktop> all = new ArrayList<>();
        find("gsettings").ifPresent(tool -> all.add(new Gnome(tool)));
        for (String version : List.of("6", "5")) {
            Optional<Path> reader = find("kreadconfig" + version);
            Optional<Path> writer = find("kwriteconfig" + version);
            if (reader.isPresent() && writer.isPresent()) {
                all.add(new Kde(reader.get(), writer.get()));
                break;
            }
        }
        Map<Desktop, Map<String, String>> known = new LinkedHashMap<>();
        for (Desktop desktop : all) {
            Map<String, String> values = desktop.read();
            if (!values.isEmpty()) {
                known.put(desktop, values);
            }
        }
        return known;
    }

    /** Whether this system has a proxy setting at all. */
    public boolean available() {
        return !desktops().isEmpty();
    }

    /** Whether chiddify changed the setting, and has not put it back. */
    public boolean set() {
        return Files.exists(file);
    }

    /** Whether programs are really sent to this port. Another program may have changed the setting since. */
    public boolean uses(int port) {
        Map<Desktop, Map<String, String>> desktops = desktops();
        return set() && !desktops.isEmpty() && desktops.entrySet().stream().allMatch(d -> d.getKey().uses(d.getValue(), port));
    }

    public void on(int port, boolean bypassLan) {
        Map<Desktop, Map<String, String>> desktops = desktops();
        if (desktops.isEmpty()) {
            throw new Failure("this system has no proxy setting that chiddify knows; it can change the one of GNOME, which other"
                    + " desktops use too (it needs gsettings and gsettings-desktop-schemas), and the one of KDE."
                    + " For programs in a terminal, use: chiddify env");
        }
        Saved old = saved().orElse(null);
        Map<String, Map<String, String>> before = new LinkedHashMap<>();
        desktops.forEach((desktop, values) -> {
            Map<String, String> kept = old == null ? null : old.before().get(desktop.name());
            if (kept == null || !desktop.uses(values, old.port())) {
                // Somebody else's choice, which is newer than the kept one.
                kept = new LinkedHashMap<>(values);
                if (desktop.uses(values, port)) {
                    // Left from a chiddify that lost its file. Putting that back would send programs nowhere.
                    kept.put(desktop.off().getKey(), desktop.off().getValue());
                }
            }
            before.put(desktop.name(), kept);
        });
        // First, so that nothing is lost when this program ends in between.
        save(new Saved(port, before));
        desktops.keySet().forEach(desktop -> desktop.write(desktop.with(port, bypassLan)));
        if (!uses(port)) {
            off();
            throw new Failure("the desktop did not take the new proxy setting; this needs a session on this computer's desktop");
        }
    }

    /** Puts back what was there before, unless somebody has changed it since. */
    public void off() {
        Optional<Saved> saved = saved();
        if (saved.isEmpty()) {
            return;
        }
        int port = saved.get().port();
        desktops().forEach((desktop, values) -> {
            Map<String, String> before = saved.get().before().get(desktop.name());
            if (before != null && desktop.uses(values, port)) {
                desktop.write(before);
            }
        });
        if (desktops().entrySet().stream().anyMatch(d -> d.getKey().uses(d.getValue(), port))) {
            // The file stays, so the next try can still do it.
            throw new Failure("the desktop did not take its old proxy setting back; change it in the desktop's network settings,"
                    + " or run this there: chiddify system-proxy off");
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            throw new Failure("cannot remove " + file + ": " + e.getMessage());
        }
    }

    private Optional<Saved> saved() {
        if (!set()) {
            return Optional.empty();
        }
        try {
            Map<String, Object> json = Json.parseObject(Files.readString(file));
            Map<String, Map<String, String>> before = new LinkedHashMap<>();
            Map<String, Object> desktops = Json.asMap(json.get("before"));
            if (desktops != null) {
                desktops.forEach((name, values) -> {
                    Map<String, String> one = new LinkedHashMap<>();
                    Map<String, Object> all = Json.asMap(values);
                    if (all != null) {
                        all.forEach((key, value) -> one.put(key, String.valueOf(value)));
                    }
                    before.put(name, one);
                });
            }
            return Optional.of(new Saved((int) Json.number(json, "port", 0), before));
        } catch (IOException | JsonException e) {
            throw new Failure("cannot read " + file + ", where the desktop's old proxy setting is: " + e.getMessage());
        }
    }

    private void save(Saved saved) {
        Map<String, Object> before = Json.object();
        saved.before().forEach((name, values) -> {
            Map<String, Object> one = Json.object();
            one.putAll(values);
            before.put(name, one);
        });
        try {
            SafeFiles.directory(file.getParent());
            SafeFiles.write(file, Json.write(Json.object("port", (long) saved.port(), "before", before)));
        } catch (IOException e) {
            throw new Failure("cannot write " + file + ": " + e.getMessage());
        }
    }

    private Optional<Path> find(String program) {
        for (String directory : env.getOrDefault("PATH", "").split(":")) {
            if (directory.startsWith("/") && Files.isExecutable(Path.of(directory, program))) {
                return Optional.of(Path.of(directory, program));
            }
        }
        return Optional.empty();
    }

    /** @return what it printed, or empty when it failed */
    private Optional<String> run(String... command) {
        try {
            ProcessBuilder builder = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD)
                    .redirectInput(Path.of("/dev/null").toFile());
            builder.environment().clear();
            builder.environment().putAll(env);
            if (!env.containsKey("DBUS_SESSION_BUS_ADDRESS")) {
                // A system service and some SSH sessions do not know where the user's session is.
                Path bus = Path.of("/run/user", String.valueOf(Files.getAttribute(Path.of("/proc/self"), "unix:uid")), "bus");
                if (Files.exists(bus)) {
                    builder.environment().put("DBUS_SESSION_BUS_ADDRESS", "unix:path=" + bus);
                }
            }
            Process process = builder.start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            return process.waitFor() == 0 ? Optional.of(output.strip()) : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Failure("interrupted");
        }
    }
}
