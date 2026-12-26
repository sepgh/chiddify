package io.github.sepgh.chiddify.core;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.model.Server;
import io.github.sepgh.chiddify.model.State;
import io.github.sepgh.chiddify.store.Paths;
import io.github.sepgh.chiddify.store.SafeFiles;
import io.github.sepgh.chiddify.store.Settings;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/** Measures servers, with the running core or with a temporary one that opens no proxy port. */
public final class Tester {
    private static final int AT_ONCE = 10;
    private static final int TIMEOUT = 6000;

    private final Path binary;
    private final Paths paths;

    public Tester(Path binary, Paths paths) {
        this.binary = binary;
        this.paths = paths;
    }

    /** @param result called once for each server, on this thread, as results arrive */
    public void test(List<Server> servers, State state, Settings settings, Optional<CoreService.Running> running,
            BiConsumer<Server, OptionalLong> result) {
        if (running.isPresent()) {
            measure(servers, settings, running.get().endpoint(), result);
            return;
        }
        Endpoint endpoint = Endpoint.create();
        Path config = null;
        Process core = null;
        Thread cleanup = null;
        try {
            config = SafeFiles.temporary(paths.core(),
                    Json.write(CoreConfig.build(state.withSelected(State.AUTO), settings, endpoint, null)));
            core = new ProcessBuilder(binary.toString(), "srun", "-c", config.toString()).directory(paths.core().toFile())
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectInput(Path.of("/dev/null").toFile()).start();
            Process started = core;
            Path file = config;
            // For Ctrl+C: nothing may be left behind.
            cleanup = new Thread(() -> {
                started.destroyForcibly();
                file.toFile().delete();
            });
            Runtime.getRuntime().addShutdownHook(cleanup);
            waitFor(endpoint, core);
            measure(servers, settings, endpoint, result);
        } catch (IOException e) {
            throw new Failure("cannot start a core for the test: " + e.getMessage());
        } finally {
            if (core != null) {
                core.destroy();
                try {
                    if (!core.waitFor(3, TimeUnit.SECONDS)) {
                        core.destroyForcibly();
                    }
                } catch (InterruptedException e) {
                    core.destroyForcibly();
                    Thread.currentThread().interrupt();
                }
            }
            try {
                if (config != null) {
                    Files.deleteIfExists(config);
                }
                if (cleanup != null) {
                    Runtime.getRuntime().removeShutdownHook(cleanup);
                }
            } catch (IOException | IllegalStateException e) {
                // Already shutting down, or the cleanup does it.
            }
        }
    }

    private static void waitFor(Endpoint endpoint, Process core) {
        try (CoreApi api = new CoreApi(endpoint)) {
            for (int i = 0; i < 200; i++) {
                if (api.ready()) {
                    return;
                }
                if (!core.isAlive()) {
                    break;
                }
                CoreService.sleep(100);
            }
        }
        throw new Failure("the core for the test did not start");
    }

    private static void measure(List<Server> servers, Settings settings, Endpoint endpoint,
            BiConsumer<Server, OptionalLong> result) {
        ExecutorService pool = Executors.newFixedThreadPool(AT_ONCE);
        try (CoreApi api = new CoreApi(endpoint)) {
            record Measured(Server server, OptionalLong delay) {}
            ExecutorCompletionService<Measured> results = new ExecutorCompletionService<>(pool);
            for (Server server : servers) {
                results.submit(() -> new Measured(server, api.delay(server.id(), settings.testUrl(), TIMEOUT)));
            }
            for (int i = 0; i < servers.size(); i++) {
                Measured measured = results.take().get();
                result.accept(measured.server(), measured.delay());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Failure("interrupted");
        } catch (ExecutionException e) {
            throw new Failure("the test failed: " + e.getCause().getMessage());
        } finally {
            pool.shutdownNow();
        }
    }
}
