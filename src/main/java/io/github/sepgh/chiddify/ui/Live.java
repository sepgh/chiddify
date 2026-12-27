package io.github.sepgh.chiddify.ui;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.app.Actions;
import io.github.sepgh.chiddify.core.CoreApi;
import io.github.sepgh.chiddify.core.CoreService.Running;
import io.github.sepgh.chiddify.model.State;
import java.util.List;
import java.util.Optional;

/**
 * Follows the connection and the saved data, which other chiddify commands can change too. The core itself sends a
 * sample every second, so nothing is polled quickly.
 */
final class Live implements Runnable {
    private static final int DETAILS_EVERY = 3;

    private final Actions actions;
    private final App app;
    private final App.Jobs jobs;
    private final Object pause = new Object();
    private boolean asked;
    private volatile boolean ended;
    private volatile CoreApi open;
    private long changed;
    private String problem;

    Live(Actions actions, App app, App.Jobs jobs) {
        this.actions = actions;
        this.app = app;
        this.jobs = jobs;
        this.changed = actions.changed();
    }

    /** Looks again now, not in two seconds. */
    void look() {
        synchronized (pause) {
            asked = true;
            pause.notifyAll();
        }
    }

    void end() {
        ended = true;
        look();
        CoreApi api = open;
        if (api != null) {
            api.close();
        }
    }

    @Override
    public void run() {
        while (!ended) {
            Optional<Running> running;
            try {
                running = actions.running();
                problem = null;
            } catch (Failure e) {
                running = Optional.empty();
                if (!e.getMessage().equals(problem)) {
                    problem = e.getMessage();
                    jobs.post(() -> app.problem(e.getMessage()));
                }
            }
            Optional<Running> now = running;
            jobs.post(() -> app.connection(now));
            reload();
            now.ifPresent(this::follow);
            // When a connection ends, the reason may be a restart that is not finished yet.
            rest(now.isPresent() ? 300 : 2000);
        }
    }

    private void follow(Running running) {
        try (CoreApi api = new CoreApi(running.endpoint())) {
            open = api;
            int[] samples = {0};
            api.speeds(speed -> {
                jobs.post(() -> app.sample(speed));
                if (app.watchesConnections()) {
                    List<CoreApi.Connection> all = api.connections();
                    jobs.post(() -> app.connections(all));
                }
                if (samples[0]++ % DETAILS_EVERY == 0) {
                    CoreApi.Totals totals = api.totals();
                    String current = api.current(State.AUTO);
                    jobs.post(() -> app.details(totals, current));
                }
                reload();
            });
        } catch (Failure e) {
            // The connection ended. The next look tells what there is now.
        } finally {
            open = null;
        }
    }

    private void reload() {
        long now = actions.changed();
        if (now != changed) {
            changed = now;
            jobs.post(app::reload);
        }
    }

    private void rest(long milliseconds) {
        synchronized (pause) {
            try {
                if (!asked && !ended) {
                    pause.wait(milliseconds);
                }
                asked = false;
            } catch (InterruptedException e) {
                ended = true;
            }
        }
    }
}
