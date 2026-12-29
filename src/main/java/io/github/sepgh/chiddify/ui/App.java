package io.github.sepgh.chiddify.ui;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;
import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.Units;
import io.github.sepgh.chiddify.app.Actions;
import io.github.sepgh.chiddify.core.CoreApi;
import io.github.sepgh.chiddify.core.CoreService.Running;
import io.github.sepgh.chiddify.importer.Input;
import io.github.sepgh.chiddify.model.Profile;
import io.github.sepgh.chiddify.model.Rejected;
import io.github.sepgh.chiddify.model.Server;
import io.github.sepgh.chiddify.model.State;
import io.github.sepgh.chiddify.store.Rules;
import io.github.sepgh.chiddify.store.Settings;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The interface without a terminal: what it shows, and what each key does. Everything here runs on one thread. Slow
 * work goes to {@link Jobs}, which brings the result back to that thread.
 */
final class App {
    /** Runs work away from the interface. */
    interface Jobs {
        /** @return ends the work early */
        Runnable start(Runnable work);

        /** Runs something on the interface's thread after a while. */
        default void after(long milliseconds, Runnable change) {
            start(() -> {
                try {
                    Thread.sleep(milliseconds);
                    post(change);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }

        /** Runs something on the interface's thread, and draws again. */
        void post(Runnable change);
    }

    /** Something that needs the whole terminal. The interface steps aside for it and comes back after it. */
    sealed interface Aside {
        /** Opens the user's editor. */
        record Edit(Path file, String example) implements Aside {}

        /** Runs one of the commands, and waits for a key at its end. */
        record Command(List<String> arguments) implements Aside {}
    }

    /** Runs a chiddify command and returns what it writes. */
    interface Commands {
        String run(List<String> arguments);
    }

    static final int LEAST_WIDTH = 60;
    static final int LEAST_HEIGHT = 15;
    private static final long NOTICE_TIME = 6_000;
    /** Kinds of work that may run next to each other, but not twice at once. */
    static final String CONNECTION = "connection";
    private static final String LISTS = "lists";
    static final String PROFILES = "profiles";
    static final String SETTINGS = "settings";
    private static final int CONNECTIONS = 4;

    private final Actions actions;
    private Look look;
    private final Jobs jobs;
    private final Runnable lookForConnection;
    private final List<Screen> screens;
    private final Map<String, String> busy = new LinkedHashMap<>();
    private volatile int screen;
    private Overlay overlay;
    private final Deque<Overlay> later = new ArrayDeque<>();
    private Prompt answered;
    private Canvas canvas;
    private boolean ended;
    private boolean tunNext;
    private Aside aside;
    private final Commands commands;
    private final Consumer<String> clipboard;

    private State state = State.empty();
    private Settings settings = Settings.DEFAULT;
    private Rules rules = new Rules(List.of(), List.of(), List.of());
    private List<CoreApi.Connection> connections = List.of();
    private boolean loaded;
    private Optional<String> news = Optional.empty();
    private Running running;
    private boolean looked;
    private String current = "";
    private CoreApi.Speed speed = new CoreApi.Speed(0, 0);
    private CoreApi.Totals totals = new CoreApi.Totals(0, 0, 0);
    final History down = new History();
    final History up = new History();
    private final Map<String, OptionalLong> delays = new HashMap<>();
    private int measured;
    private final Set<String> testing = new HashSet<>();
    private Runnable endTest;

    private String notice = "";
    private Style noticeStyle = Style.EMPTY;
    private long noticeUntil;

    /**
     * @param lookForConnection asks for a fresh look at the connection, after this program changed it
     * @param clipboard gets text that the user copies
     */
    App(Actions actions, Look look, Jobs jobs, Runnable lookForConnection, Commands commands, Consumer<String> clipboard) {
        this.actions = actions;
        this.look = look;
        this.jobs = jobs;
        this.lookForConnection = lookForConnection;
        this.commands = commands;
        this.clipboard = clipboard;
        this.screens = List.of(new HomeScreen(this), new ServersScreen(this), new ProfilesScreen(this), new RulesScreen(this),
                new ConnectionsScreen(this), new LogsScreen(this), new SettingsScreen(this));
        reload();
    }

    // What the screens show

    Look look() {
        return look;
    }

    State state() {
        return state;
    }

    Actions actions() {
        return actions;
    }

    Optional<Running> running() {
        return Optional.ofNullable(running);
    }

    CoreApi.Speed speed() {
        return speed;
    }

    CoreApi.Totals totals() {
        return totals;
    }

    boolean ended() {
        return ended;
    }

    /** The newer version of chiddify that a look in the background found. */
    Optional<String> news() {
        return news;
    }

    Settings settings() {
        return settings;
    }

    Rules rules() {
        return rules;
    }

    List<CoreApi.Connection> connections() {
        return connections;
    }

    /** Asked from another thread: the list is only needed while somebody looks at it. */
    boolean watchesConnections() {
        return screen == CONNECTIONS;
    }

    void aside(Aside wanted) {
        aside = wanted;
    }

    /** What to do outside the interface now, once. */
    Optional<Aside> takeAside() {
        Optional<Aside> taken = Optional.ofNullable(aside);
        aside = null;
        return taken;
    }

    boolean hasAside() {
        return aside != null;
    }

    void copy(String text, String what) {
        clipboard.accept(text);
        notice("Copied " + what);
    }

    /** Shows what a command writes. */
    void report(String title, String... arguments) {
        work(title, title, () -> {
            String text = commands.run(List.of(arguments));
            jobs.post(() -> openLater(new Reader(this, title, text.lines().toList())));
            return null;
        });
    }

    Jobs jobs() {
        return jobs;
    }

    /** For changes that a running connection gets only when it starts again. */
    String waiting() {
        return running == null ? "" : ". Press R to use it now";
    }

    /** The id of the server that carries the traffic, or "" when there is none. */
    String current() {
        return running == null ? "" : state.selected().equals(State.AUTO) ? current : state.selected();
    }

    /** The name of the server in use, or of the one that would be used. */
    String serverName() {
        if (!state.selected().equals(State.AUTO)) {
            return state.server(state.selected()).map(Server::name).orElse("");
        }
        String name = running == null ? null : running.names().get(current);
        return name == null ? "Fastest server" : name + " (fastest)";
    }

    /** Empty when it was not tested yet; a measured server that did not answer has an empty number. */
    Optional<OptionalLong> delay(String id) {
        return Optional.ofNullable(delays.get(id));
    }

    /** Another number after each new delay. */
    int measured() {
        return measured;
    }

    boolean testing(String id) {
        return testing.contains(id);
    }

    boolean testing() {
        return endTest != null;
    }

    String busy(String kind) {
        return busy.get(kind);
    }

    // News from outside

    void reload() {
        try {
            state = actions.state();
            news = actions.news();
            loaded = true;
        } catch (Failure e) {
            if (loaded || notice.isEmpty()) {
                problem(e.getMessage());
            }
        }
        try {
            settings = actions.settings();
            look = look.withPlainIcons(settings.plainIcons());
            rules = actions.rules();
        } catch (Failure e) {
            // The last good ones stay on the screen.
            problem(e.getMessage());
        }
    }

    void connections(List<CoreApi.Connection> now) {
        connections = now;
    }

    void connection(Optional<Running> now) {
        looked = true;
        running = now.orElse(null);
        if (running == null) {
            speed = new CoreApi.Speed(0, 0);
            totals = new CoreApi.Totals(0, 0, 0);
            current = "";
            connections = List.of();
            down.clear();
            up.clear();
        }
    }

    void sample(CoreApi.Speed now) {
        speed = now;
        down.add(now.down());
        up.add(now.up());
    }

    void details(CoreApi.Totals now, String server) {
        totals = now;
        current = server;
    }

    // Messages and boxes

    void notice(String text) {
        say(text, look.good(), NOTICE_TIME);
    }

    void problem(String text) {
        say("✕ " + text, look.bad(), NOTICE_TIME * 2);
        if (canvas != null && text.length() > 70) {
            openLater(new Reader(this, "Problem", List.of(text)));
        }
    }

    private void say(String text, Style style, long time) {
        notice = text;
        noticeStyle = style;
        noticeUntil = System.currentTimeMillis() + time;
    }

    Overlay overlay() {
        return overlay;
    }

    void open(Overlay box) {
        overlay = box;
    }

    /** For boxes that the user did not just ask for: they wait until nothing else is open and nobody types. */
    void openLater(Overlay box) {
        later.add(box);
    }

    /** Runs what follows an answer. When that fails, the question comes back with the answer in it. */
    void answer(Prompt prompt, Runnable then) {
        answered = prompt;
        try {
            then.run();
        } finally {
            answered = null;
        }
    }

    void close() {
        overlay = null;
    }

    // Work

    /** @param work returns what to tell the user when it is done, or null */
    void work(String kind, String label, Supplier<String> work) {
        Prompt from = answered;
        if (busy.containsKey(kind)) {
            if (from != null) {
                from.failed("Wait: " + busy.get(kind).toLowerCase(java.util.Locale.ROOT) + ". Then press Enter again");
                open(from);
                return;
            }
            say("Wait: " + busy.get(kind).toLowerCase(java.util.Locale.ROOT), look.warning(), NOTICE_TIME);
            return;
        }
        busy.put(kind, label);
        jobs.start(() -> {
            Runnable result;
            try {
                String done = work.get();
                if (kind.equals(CONNECTION) && actions.listsMissing() && actions.runningIfKnown().isPresent()) {
                    // The core reads them at once, so nobody has to wait for them.
                    jobs.post(this::loadLists);
                }
                Optional<String> names = kind.equals(CONNECTION) ? actions.namesProblem().or(actions::systemProxyProblem) : Optional.empty();
                result = () -> {
                    if (names.isPresent()) {
                        say("Careful: " + names.get(), look.warning(), NOTICE_TIME);
                    } else if (done != null) {
                        notice(done);
                    }
                };
            } catch (Failure e) {
                result = () -> failed(from, e.getMessage());
            } catch (RuntimeException e) {
                result = () -> failed(from, "this is a bug: " + e);
            }
            Runnable last = result;
            jobs.post(() -> {
                busy.remove(kind);
                reload();
                last.run();
                lookForConnection.run();
            });
        });
    }

    private void loadLists() {
        if (busy.containsKey(LISTS)) {
            // That job looks again at its end.
            return;
        }
        work(LISTS, "Loading rule lists", () -> {
            int all = 0;
            // Another rule may have come while this was busy. A list that does not load ends this with a message.
            for (int now = -1; now != 0 && actions.listsMissing(); all += now) {
                now = actions.loadLists(false);
            }
            return all == 0 ? null : "Loaded " + count(all, "rule list");
        });
    }

    private void failed(Prompt from, String text) {
        if (from == null) {
            problem(text);
            return;
        }
        from.failed(text);
        if (overlay == null) {
            open(from);
        } else {
            openLater(from);
        }
    }

    void toggleConnection() {
        if (running != null) {
            work(CONNECTION, "Disconnecting", () -> {
                actions.down();
                jobs.post(() -> connection(Optional.empty()));
                return "Disconnected";
            });
        } else if (state.active().isEmpty()) {
            problem("There is no server yet. Press a to add one");
        } else {
            work(CONNECTION, "Connecting", () -> {
                Optional<Running> now = actions.up().or(actions::running);
                jobs.post(() -> connection(now));
                return "Connected";
            });
        }
    }

    void restart() {
        if (state.active().isEmpty()) {
            toggleConnection();
            return;
        }
        // Also without a known connection: this is what helps when the core runs and cannot be reached.
        work(CONNECTION, "Connecting again", () -> {
            actions.restart();
            return "Connected again";
        });
    }

    /** Uses a server now, and connects when there is no connection. */
    void use(String id) {
        boolean connect = running == null;
        work(CONNECTION, connect ? "Connecting" : "Changing the server", () -> {
            actions.use(id);
            if (connect) {
                Optional<Running> now = actions.up().or(actions::running);
                jobs.post(() -> connection(now));
            }
            return "Using " + (id.equals(State.AUTO) ? "the fastest server"
                    : actions.state().server(id).map(Server::name).orElse("another server"));
        });
    }

    void nextMode() {
        String next = State.MODES.get((State.MODES.indexOf(state.mode()) + 1) % State.MODES.size());
        work(CONNECTION, "Changing the mode", () -> {
            actions.mode(next);
            return "Mode: " + next + switch (next) {
                case "rule" -> ", private networks stay direct";
                case "global" -> ", everything goes through the server";
                default -> ", nothing goes through the server";
            };
        });
    }

    void toggleTun() {
        if (busy.containsKey(CONNECTION)) {
            say("Wait: " + busy.get(CONNECTION).toLowerCase(java.util.Locale.ROOT), look.warning(), NOTICE_TIME);
        } else if (running != null && running.tun() || state.tun()) {
            work(CONNECTION, "Turning TUN off", () -> {
                actions.tunOff();
                return "TUN is off";
            });
        } else if (state.active().isEmpty()) {
            problem("There is no server yet. Press a to add one");
        } else if (!actions.service(false).system()) {
            open(new Confirm(this, "TUN", "It needs chiddify's system service. Install it now?", () -> {
                tunNext = true;
                aside(new Aside.Command(List.of("service", "install")));
            }));
        } else if (actions.serviceOutdated()) {
            open(new Confirm(this, "TUN", "The system service is from an older version. Renew it now?", () -> {
                tunNext = true;
                aside(new Aside.Command(List.of("service", "install")));
            }));
        } else {
            work(CONNECTION, "Turning TUN on", () -> {
                Running now = actions.tryTun();
                jobs.post(() -> {
                    connection(Optional.of(now));
                    Trial trial = new Trial(this, overlay, overlay != null || screens.get(screen).typing());
                    open(trial);
                    jobs.after(Trial.SECONDS * 1000L, () -> {
                        if (overlay == trial) {
                            endTrial(false);
                        }
                    });
                });
                return null;
            });
        }
    }

    void toggleSystemProxy() {
        boolean on = !state.systemProxy();
        work(CONNECTION, on ? "Turning the system proxy on" : "Turning the system proxy off", () -> {
            if (!on) {
                actions.systemProxyOff();
                return "The system proxy is off";
            }
            return "The system proxy is on" + (actions.systemProxyOn() ? "" : ", from the next connection");
        });
    }

    /** The user is back from a command that had the whole terminal. */
    void back() {
        reload();
        if (tunNext && actions.service(false).system() && !actions.serviceOutdated()) {
            toggleTun();
        }
        tunNext = false;
    }

    void endTrial(boolean keep) {
        Overlay below = overlay instanceof Trial trial ? trial.below() : null;
        close();
        if (below != null) {
            open(below);
        }
        work(CONNECTION, keep ? "Keeping TUN" : "Turning TUN off", () -> {
            if (keep) {
                actions.keepTun();
                return "TUN stays on, also for later connections";
            }
            actions.tunOff();
            return "TUN is off again";
        });
    }

    void test(List<Server> servers) {
        if (servers.isEmpty()) {
            return;
        }
        if (endTest != null) {
            say("A test is running. Esc ends it", look.warning(), NOTICE_TIME);
            return;
        }
        servers.forEach(s -> testing.add(s.id()));
        // Until the work has started there is nothing to end.
        endTest = () -> { };
        Runnable end = jobs.start(() -> {
            String problem = null;
            try {
                actions.test(servers, (server, delay) -> jobs.post(() -> {
                    if (testing.remove(server.id())) {
                        delays.put(server.id(), delay);
                        measured++;
                    }
                }));
            } catch (Failure e) {
                problem = e.getMessage();
            } catch (RuntimeException e) {
                problem = "this is a bug: " + e;
            }
            String last = problem;
            jobs.post(() -> {
                boolean stopped = !testing.isEmpty() && "interrupted".equals(last);
                testing.clear();
                endTest = null;
                if (stopped) {
                    notice("The test was ended");
                } else if (last != null) {
                    problem(last);
                } else {
                    long answered = servers.stream().filter(s -> delays.getOrDefault(s.id(), OptionalLong.empty()).isPresent())
                            .count();
                    notice(answered + " of " + servers.size() + (servers.size() == 1 ? " server answered" : " servers answered"));
                }
            });
        });
        if (endTest != null) {
            endTest = end;
        }
    }

    void endTest() {
        if (endTest != null) {
            endTest.run();
        }
    }

    /** Asks for a link, and shows the pasted one so that nothing is imported by accident. */
    void askForLink(String text) {
        open(new Prompt(this, "Add", "A link, a subscription address or a file. You can paste a whole list.", text, this::add));
    }

    private void add(String text) {
        work(PROFILES, "Adding", () -> {
            Input input = Actions.read(actions.typed(text.strip()));
            Actions.Added result;
            if (input instanceof Input.Subscription subscription) {
                Optional<Profile> known = actions.known(subscription);
                if (known.isPresent()) {
                    return "You had this already. " + report(actions.update(known.get(), actions.proxy()));
                }
                result = actions.add(subscription, subscription.name(), null);
            } else {
                result = actions.add((Input.Entries) input, null);
            }
            if (!result.rejected().isEmpty()) {
                jobs.post(() -> openLater(new Reader(this, "Left out", rejected(result.rejected()))));
            }
            if (result.added() + result.known() == 0) {
                throw new Failure("Nothing was added");
            }
            return "Added " + count(result.added(), "server") + " to " + result.profile().name()
                    + (result.known() > 0 ? ", " + result.known() + " were there already" : "") + waiting(result.added() > 0);
        });
    }

    void update(List<Profile> profiles) {
        if (profiles.isEmpty()) {
            problem("There is no subscription to update");
            return;
        }
        work(PROFILES, profiles.size() == 1 ? "Updating " + profiles.getFirst().name() : "Updating all subscriptions", () -> {
            List<Actions.Updated> results = new ArrayList<>();
            var via = actions.proxy();
            for (Profile profile : profiles) {
                results.add(actions.update(profile, via));
                jobs.post(this::reload);
            }
            if (results.size() == 1) {
                return report(results.getFirst());
            }
            List<String> failed = results.stream().filter(r -> r.fresh().problem() != null)
                    .map(r -> r.old().name() + ": " + r.fresh().problem()).toList();
            if (!failed.isEmpty()) {
                throw new Failure("Not updated, the old servers stay. " + String.join("; ", failed));
            }
            return "Updated " + count(results.size(), "subscription")
                    + waiting(results.stream().anyMatch(r -> r.added() + r.removed() > 0));
        });
    }

    private String report(Actions.Updated result) {
        if (result.fresh().problem() != null) {
            throw new Failure(result.old().name() + " was not updated, its old servers stay: " + result.fresh().problem());
        }
        return result.old().name() + ": " + count(result.fresh().visible().size(), "server") + ", " + result.added()
                + " new, " + result.removed() + " gone" + waiting(result.added() + result.removed() > 0);
    }

    private String waiting(boolean changed) {
        return changed && running != null ? ". Press R to use the new list" : "";
    }

    static List<String> rejected(List<Rejected> rejected) {
        return rejected.stream().map(r -> "  " + r.entry() + ": " + r.reason()).toList();
    }

    static String count(long n, String one) {
        return n + " " + one + (n == 1 ? "" : "s");
    }

    // Keys and mouse

    void show(int index) {
        screen = Math.floorMod(index, screens.size());
        screens.get(screen).shown();
    }

    private List<Action> everywhere() {
        List<Action> all = new ArrayList<>();
        all.add(new Action("a", "", "Add a link, subscription or file", () -> askForLink("")));
        all.add(new Action("R", "", "Connect again with the newest servers and settings", this::restart));
        for (int i = 0; i < screens.size(); i++) {
            int index = i;
            all.add(new Action(String.valueOf(i + 1), "", "Go to " + screens.get(i).title(), () -> show(index)));
        }
        all.add(new Action(":", "find", "Find a command", this::palette));
        all.add(new Action("?", "help", "Help", this::help));
        all.add(new Action("q", running == null ? "quit" : "detach", running == null ? "Quit"
                : "Quit; the connection keeps running", () -> ended = true));
        return all;
    }

    private List<Action> actionsNow() {
        List<Action> all = new ArrayList<>(screens.get(screen).actions());
        all.addAll(everywhere());
        return all;
    }

    private void palette() {
        Map<String, Action> all = new LinkedHashMap<>();
        actionsNow().forEach(a -> all.putIfAbsent(a.name(), a));
        // Actions of the other screens open that screen first.
        for (int i = 0; i < screens.size(); i++) {
            int index = i;
            for (Action a : screens.get(i).actions()) {
                all.putIfAbsent(a.name(), new Action("", "", a.name(), () -> {
                    show(index);
                    a.run().run();
                }));
            }
        }
        all.remove("Find a command");
        open(new Palette(this, List.copyOf(all.values())));
    }

    private void help() {
        List<String> lines = new ArrayList<>();
        lines.add(screens.get(screen).title());
        screens.get(screen).actions().stream().filter(a -> !a.key().isEmpty()).forEach(a -> lines.add(help(a)));
        lines.add("");
        lines.add("Everywhere");
        everywhere().forEach(a -> lines.add(help(a)));
        lines.add("  Tab       Next screen");
        lines.add("  ↑↓ jk     Move, PageUp and PageDown for more");
        lines.add("  Paste     A link that you paste is added");
        open(new Reader(this, "Help", lines));
    }

    private static String help(Action a) {
        return "  " + a.key() + " ".repeat(Math.max(10 - a.key().length(), 1)) + a.name();
    }

    void key(String key) {
        if (key.equals("Ctrl+c")) {
            ended = true;
            return;
        }
        if (overlay != null) {
            overlay.key(key);
            return;
        }
        Screen now = screens.get(screen);
        if (now.key(key) || now.typing()) {
            return;
        }
        switch (key) {
            case "Tab", "Right", "l" -> show(screen + 1);
            case "Shift+Tab", "Left", "h" -> show(screen - 1);
            default -> actionsNow().stream().filter(a -> a.key().equals(key)).findFirst().ifPresent(a -> a.run().run());
        }
    }

    void paste(String text) {
        if (overlay != null) {
            overlay.paste(text);
        } else if (screens.get(screen).typing()) {
            screens.get(screen).paste(text);
        } else if (!text.isBlank()) {
            askForLink(text.strip());
        }
    }

    void click(int x, int y) {
        if (canvas != null) {
            canvas.click(x, y);
        }
    }

    void scroll(int by) {
        if (overlay != null) {
            overlay.scroll(by);
        } else {
            screens.get(screen).scroll(by);
        }
    }

    // Drawing

    void render(Buffer buffer) {
        Rect area = buffer.area();
        canvas = new Canvas(buffer, look);
        if (area.width() < LEAST_WIDTH || area.height() < LEAST_HEIGHT) {
            canvas.text(0, 0, area.width(), "chiddify needs " + LEAST_WIDTH + "x" + LEAST_HEIGHT + ", this is "
                    + area.width() + "x" + area.height(), look.plain());
            canvas.text(0, 1, area.width(), "q quits", look.secondary());
            return;
        }
        int width = area.width();
        canvas.box(area, "");
        top(width);
        status(width);
        canvas.text(0, 2, width, "├" + "─".repeat(width - 2) + "┤", look.border());
        Rect body = new Rect(1, 3, width - 2, area.height() - 5);
        screens.get(screen).render(canvas, body);
        if (overlay == null && !screens.get(screen).typing()) {
            overlay = later.poll();
        }
        if (overlay != null) {
            // Clicks beside the box must not reach the screen behind it.
            canvas.onClick(body, () -> { });
            overlay.render(canvas, body);
        }
        message(width, area.height() - 2);
        bottom(width, area.height() - 1);
    }

    private void top(int width) {
        int titles = screens.stream().mapToInt(s -> s.title().length() + 5).sum();
        int briefs = screens.stream().mapToInt(s -> s.brief().length() + 5).sum();
        boolean all = briefs + 2 < width;
        boolean full = titles + 14 < width;
        int x = full ? canvas.text(2, 0, width, " chiddify ", look.accent().bold()) + 1 : 2;
        for (int i = 0; i < screens.size(); i++) {
            int index = i;
            String label = " " + (i + 1) + (full ? " " + screens.get(i).title() : all || i == screen ? " " + screens.get(i).brief() : "") + " ";
            canvas.text(x, 0, width - x - 1, label, i == screen ? look.accent().reversed().bold() : look.secondary());
            canvas.onClick(new Rect(x, 0, label.length(), 1), () -> {
                // The question about TUN needs an answer.
                if (!(overlay instanceof Trial)) {
                    close();
                    show(index);
                }
            });
            x += label.length() + 1;
        }
    }

    private void status(int width) {
        String working = busy.get(CONNECTION);
        String word = working != null ? "◌ " + working + "…" : running != null ? "● Connected"
                : looked ? "○ Not connected" : "◌ Looking…";
        int x = canvas.text(2, 1, 30, word, working != null ? look.warning() : running != null ? look.good() : look.secondary());
        int end = width - 2;
        if (running != null) {
            end = canvas.right(end, 1, 30, "↓ " + Units.bytes(speed.down()) + "/s  ↑ " + Units.bytes(speed.up()) + "/s",
                    look.plain());
        }
        if (running != null && running.tun()) {
            x = canvas.text(x + 3, 1, end - x - 4, "TUN", look.accent());
        }
        x = canvas.text(x + 3, 1, end - x - 4, state.mode(), look.secondary());
        String delay = delay(current()).filter(OptionalLong::isPresent).map(d -> " · " + d.getAsLong() + " ms").orElse("");
        if (!state.active().isEmpty()) {
            int room = end - x - 5 - delay.length();
            x = canvas.text(x + 3, 1, room, serverName(), look.strong());
            canvas.text(x, 1, end - x - 1, delay, look.secondary());
        }
    }

    private void message(int width, int y) {
        String working = busy.get(PROFILES);
        if (System.currentTimeMillis() < noticeUntil) {
            canvas.text(2, y, width - 4, notice, noticeStyle);
        } else if (working != null) {
            canvas.text(2, y, width - 4, "◌ " + working + "…", look.warning());
        } else if (endTest != null) {
            canvas.text(2, y, width - 4, "◌ Testing, " + testing.size() + " to go · Esc ends it", look.warning());
        }
    }

    private void bottom(int width, int y) {
        int x = 2;
        if (overlay != null) {
            canvas.text(x, y, width - 4, " " + overlay.hints() + " ", look.secondary());
            return;
        }
        // The keys that work everywhere always have their place on the right.
        List<Action> always = everywhere().stream().filter(a -> !a.hint().isEmpty()).toList();
        int end = width - 2 - always.stream().mapToInt(App::length).sum();
        int right = end;
        for (Action a : always) {
            right = hint(a, right, y);
        }
        for (Action a : screens.get(screen).actions()) {
            if (!a.hint().isEmpty()) {
                if (x + length(a) > end) {
                    break;
                }
                x = hint(a, x, y);
            }
        }
    }

    private static int length(Action a) {
        return a.key().length() + a.hint().length() + 3;
    }

    private int hint(Action a, int x, int y) {
        canvas.onClick(new Rect(x, y, length(a), 1), a.run());
        int next = canvas.text(x, y, length(a), " " + a.key(), look.accent());
        return canvas.text(next, y, length(a), " " + a.hint() + " ", look.secondary());
    }
}
