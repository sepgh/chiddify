package io.github.sepgh.chiddify.core;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.Text;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.json.JsonException;
import io.github.sepgh.chiddify.model.State;
import io.github.sepgh.chiddify.store.Lists;
import io.github.sepgh.chiddify.store.Paths;
import io.github.sepgh.chiddify.store.SafeFiles;
import io.github.sepgh.chiddify.store.Settings;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * The core as a systemd unit: the user's own one, or the {@link SystemService}. It belongs to systemd, so it goes on when
 * chiddify ends.
 */
public final class CoreService {
    private static final Duration START = Duration.ofSeconds(20);

    /** The file lock is for other processes. Two threads of this one would get an exception from it. */
    private static final ReentrantLock THREADS = new ReentrantLock();

    private final Path binary;
    private final Paths paths;
    private final String unit;
    private final boolean system;

    /** @param system use the system service and not the unit with this name */
    public CoreService(Path binary, Paths paths, String unit, boolean system) {
        this.binary = binary;
        this.paths = paths;
        this.unit = system ? SystemService.UNIT : unit + ".service";
        this.system = system;
    }

    /**
     * @param since when it started, in seconds since 1970
     * @param names the servers it has, by id. The saved ones may be newer.
     */
    public record Running(Endpoint endpoint, long since, long pid, int proxyPort, boolean tun,
            Map<String, String> names) {
        public InetSocketAddress proxy() {
            return new InetSocketAddress(InetAddress.getLoopbackAddress(), proxyPort);
        }
    }

    record Finished(int exitCode, String output) {}

    /** Starting and stopping, one chiddify at a time. Not to be nested. */
    public <T> T exclusively(Supplier<T> action) {
        THREADS.lock();
        try {
            SafeFiles.directory(paths.core());
            try (FileChannel channel = FileChannel.open(paths.core().resolve("lock"), StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE); FileLock lock = channel.lock()) {
                return action.get();
            }
        } catch (IOException e) {
            throw new Failure("cannot use " + paths.core() + ": " + e.getMessage());
        } finally {
            THREADS.unlock();
        }
    }

    /** Also true while systemd waits before it starts a crashed core again. */
    public boolean exists() {
        String shown = systemctl("show", unit, "-p", "ActiveState").output();
        return !shown.contains("=inactive") && !shown.contains("=failed");
    }

    /** The running core. After a crash, this waits for systemd to start it again. */
    public Optional<Running> running() {
        for (int i = 0; ; i++) {
            Optional<Running> running = look();
            if (running.isEmpty() && exists() && i < 60) {
                sleep(100);
                continue;
            }
            if (running.isEmpty() && i >= 60) {
                throw new Failure("the core keeps crashing; see: chiddify logs");
            }
            if (i > 0 && running.isPresent()) {
                try (CoreApi api = new CoreApi(running.get().endpoint())) {
                    for (int j = 0; j < 30 && !api.ready(); j++) {
                        sleep(100);
                    }
                }
            }
            return running;
        }
    }

    private Optional<Running> look() {
        Finished shown = systemctl("show", unit, "--timestamp=unix", "-p", "ActiveState,ActiveEnterTimestamp,MainPID");
        if (shown.exitCode() != 0) {
            throw new Failure("chiddify needs a systemd user session, and there is none here (" + Text.name(shown.output()) + ")");
        }
        long since = 0;
        long pid = 0;
        boolean active = false;
        for (String line : shown.output().lines().toList()) {
            String value = line.substring(line.indexOf('=') + 1);
            if (line.startsWith("ActiveState=")) {
                active = value.equals("active");
            } else if (line.startsWith("ActiveEnterTimestamp=") && value.matches("@\\d+")) {
                since = Long.parseLong(value.substring(1));
            } else if (line.startsWith("MainPID=") && value.matches("\\d+")) {
                pid = Long.parseLong(value);
            }
        }
        if (!active) {
            return Optional.empty();
        }
        try {
            Map<String, Object> api = Json.parseObject(Files.readString(apiFile()));
            Endpoint endpoint = new Endpoint((int) Json.number(api, "port", 0), Json.string(api, "secret", ""));
            Map<String, String> names = new HashMap<>();
            Map<String, Object> saved = Json.asMap(api.get("names"));
            if (saved != null) {
                saved.forEach((id, name) -> names.put(id, String.valueOf(name)));
            }
            return Optional.of(new Running(endpoint, since, pid, (int) Json.number(api, "proxy_port", 0),
                    Json.bool(api, "tun", false), names));
        } catch (IOException | JsonException e) {
            throw new Failure("the core is running, but its connection details are lost; try: chiddify restart");
        }
    }

    public boolean system() {
        return system;
    }

    /** @param tun take the traffic of every program, which only the system service can */
    public Running start(State state, Settings settings, boolean tun) {
        Endpoint endpoint = Endpoint.create();
        Lists lists = new Lists(paths.lists());
        try {
            lists.prepare(settings.rules());
            lists.sweep(settings.rules());
        } catch (IOException e) {
            throw new Failure("cannot write to " + paths.lists() + ": " + e.getMessage());
        }
        String config = Json.write(CoreConfig.build(state, settings, endpoint, paths.core().resolve("cache.db"), tun, lists));
        requireFree(settings);
        Map<String, Object> names = Json.object();
        state.active().forEach(s -> names.put(s.id(), s.name()));
        try {
            SafeFiles.write(configFile(), config);
            SafeFiles.write(apiFile(), Json.write(Json.object("port", (long) endpoint.port(), "secret", endpoint.secret(),
                    "proxy_port", (long) settings.port(), "tun", tun, "names", names)));
        } catch (IOException e) {
            throw new Failure("cannot write to " + paths.core() + ": " + e.getMessage());
        }
        systemctl("reset-failed", unit);
        Finished started = system ? systemctl("start", unit) : run("systemd-run", "--user", "--quiet", "--collect", "--unit=" + unit,
                "--description=chiddify connection", "-p", "Restart=on-failure", "-p", "RestartSec=3", "-p", "UMask=0077",
                "-p", "NoNewPrivileges=yes", "-p", "WorkingDirectory=" + paths.core(), "--",
                binary.toString(), "srun", "-c", configFile().toString());
        if (started.exitCode() != 0) {
            throw new Failure("systemd could not start the core: " + Text.name(started.output()));
        }
        try (CoreApi api = new CoreApi(endpoint)) {
            long end = System.nanoTime() + START.toNanos();
            while (System.nanoTime() < end) {
                if (api.ready()) {
                    // The core remembers an older choice, which may not be the user's last one.
                    api.select(state.selected());
                    api.mode(state.mode());
                    return running().orElseThrow(() -> new Failure("the core stopped right after its start"));
                }
                if (restarted()) {
                    break;
                }
                sleep(100);
            }
        } catch (Failure e) {
            stop();
            throw e;
        }
        String why = lastError();
        stop();
        throw new Failure("the core did not start" + (why.isEmpty() ? "" : ": " + why));
    }

    public void stop() {
        Finished stopped = systemctl("stop", unit);
        // 5 is "not loaded": it was not running.
        if (stopped.exitCode() != 0 && stopped.exitCode() != 5) {
            throw new Failure("systemd could not stop the core: " + Text.name(stopped.output()));
        }
        try {
            Files.deleteIfExists(apiFile());
            Files.deleteIfExists(configFile());
        } catch (IOException e) {
            // They are private, and the next start replaces them.
        }
    }

    /** The command that shows the core's log. */
    public List<String> logCommand(boolean follow, int lines) {
        List<String> command = new ArrayList<>(List.of("journalctl", "--unit=" + unit, "--output=cat", "--no-pager",
                "--lines=" + lines));
        if (!system) {
            command.add("--user");
        }
        if (follow) {
            command.add("--follow");
        }
        return command;
    }

    private Path configFile() {
        return paths.core().resolve("config.json");
    }

    private Path apiFile() {
        return paths.core().resolve("api.json");
    }

    private boolean restarted() {
        Finished shown = systemctl("show", unit, "-p", "NRestarts,ActiveState");
        return !shown.output().contains("NRestarts=0") || shown.output().contains("ActiveState=failed")
                || shown.output().contains("SubState=auto-restart") || shown.output().contains("ActiveState=activating");
    }

    private String lastError() {
        String log = run(logCommand(false, 20).toArray(String[]::new)).output().replaceAll("\u001b\\[[0-9;]*m", "");
        List<String> errors = log.lines().filter(l -> l.startsWith("FATAL")).toList();
        return errors.isEmpty() ? "" : Text.name(errors.getLast().replaceFirst("^FATAL\\[\\d+\\]\\s*", ""));
    }

    private static void requireFree(Settings settings) {
        try (ServerSocket socket = new ServerSocket()) {
            socket.setReuseAddress(true);
            socket.bind(settings.allowLan() ? new InetSocketAddress(settings.port())
                    : new InetSocketAddress(InetAddress.getLoopbackAddress(), settings.port()));
        } catch (IOException e) {
            throw new Failure("port " + settings.port() + " is already used by another program; choose another with"
                    + " \"port = NUMBER\" in the settings file");
        }
    }

    /** Turns TUN off after a while, also when this program or its terminal is gone by then. Again, it waits anew. */
    public void startUndo() {
        Finished started = systemctl("restart", SystemService.UNDO);
        if (started.exitCode() != 0) {
            throw new Failure("systemd could not start the timer that turns TUN off again: " + Text.name(started.output()));
        }
    }

    /** @return whether it was still waiting */
    public boolean stopUndo() {
        boolean waiting = systemctl("is-active", SystemService.UNDO).exitCode() == 0;
        Finished stopped = systemctl("stop", SystemService.UNDO);
        // 5 is "not loaded".
        if (stopped.exitCode() != 0 && stopped.exitCode() != 5) {
            throw new Failure("systemd could not stop the timer that turns TUN off: " + Text.name(stopped.output()));
        }
        return waiting;
    }

    /** Also when it is already at work. */
    public void endUndo() {
        stopUndo();
        systemctl("stop", SystemService.UNDOING);
    }

    private Finished systemctl(String... arguments) {
        return systemctl(system, arguments);
    }

    static Finished systemctl(boolean system, String... arguments) {
        // Nobody answers a question for a password here.
        List<String> command = new ArrayList<>(List.of("systemctl", system ? "--no-ask-password" : "--user"));
        command.addAll(List.of(arguments));
        return run(command.toArray(String[]::new));
    }

    /**
     * Whether programs look names up outside the tunnel. systemd-resolved asks the name servers of each network
     * interface directly, unless the tunnel has one too. Without systemd-resolved, lookups go into the tunnel anyway.
     */
    public static boolean namesOutsideTunnel() {
        if (run("systemctl", "is-active", "--quiet", "systemd-resolved.service").exitCode() != 0) {
            return false;
        }
        // The core registers its name server a moment after its start.
        for (int i = 0; i < 15; i++) {
            Finished servers = run("resolvectl", "dns", CoreConfig.TUN);
            // "Link 3 (chiddify0): 172.19.0.2"
            if (servers.exitCode() != 0 || !servers.output().strip().endsWith(":")) {
                return false;
            }
            sleep(200);
        }
        return true;
    }

    private static Finished run(String... command) {
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true)
                    .redirectInput(Path.of("/dev/null").toFile()).start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            return new Finished(process.waitFor(), output);
        } catch (IOException e) {
            throw new Failure("cannot run " + command[0] + "; chiddify needs systemd");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Failure("interrupted");
        }
    }

    static void sleep(long milliseconds) {
        try {
            Thread.sleep(milliseconds);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Failure("interrupted");
        }
    }
}
