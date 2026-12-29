package io.github.sepgh.chiddify.ui;

import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;
import io.github.sepgh.chiddify.Units;
import io.github.sepgh.chiddify.model.Profile;
import io.github.sepgh.chiddify.model.Server;
import io.github.sepgh.chiddify.model.Usage;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** The connection at a glance. */
final class HomeScreen implements Screen {
    private final App app;

    HomeScreen(App app) {
        this.app = app;
    }

    @Override
    public String title() {
        return "Home";
    }

    @Override
    public List<Action> actions() {
        boolean connected = app.running().isPresent();
        return List.of(
                new Action("Space", connected ? "disconnect" : "connect", connected ? "Disconnect" : "Connect",
                        app::toggleConnection),
                new Action("m", "mode", "Next mode: rule, global, direct", app::nextMode),
                new Action("T", "TUN", "Turn TUN on or off: the traffic of every program", app::toggleTun),
                new Action("P", "proxy", "Turn the system proxy on or off: programs that follow the desktop's setting",
                        app::toggleSystemProxy),
                new Action("t", "test", "Test the server in use", this::test),
                new Action("a", "add", "Add a link, subscription or file", () -> app.askForLink("")),
                new Action("Esc", "", "End the test", app::endTest));
    }

    private void test() {
        String id = app.current().isEmpty() ? app.state().selected() : app.current();
        Optional<Server> server = app.state().server(id);
        app.test(server.map(List::of).orElseGet(() -> app.state().active().stream().filter(s -> !s.helper()).toList()));
    }

    /** The profile that the server in use belongs to. */
    private Optional<Profile> profile() {
        String id = app.current().isEmpty() ? app.state().selected() : app.current();
        List<Profile> enabled = app.state().profiles().stream().filter(Profile::enabled).toList();
        Optional<Profile> owner = enabled.stream().filter(p -> p.servers().stream().anyMatch(s -> s.id().equals(id))).findFirst();
        return owner.isPresent() || enabled.size() != 1 ? owner : Optional.of(enabled.getFirst());
    }

    @Override
    public void render(Canvas canvas, Rect area) {
        if (app.state().profiles().isEmpty()) {
            welcome(canvas, area);
            return;
        }
        int x = area.x() + 2;
        int half = area.width() >= 74 ? area.width() / 2 : area.width();
        boolean two = half < area.width();
        int y = area.y();
        int right = two ? area.x() + half + 1 : x;
        int width = half - 4;
        Optional<Profile> profile = profile();
        Usage usage = profile.map(Profile::usage).orElse(null);
        long now = Instant.now().getEpochSecond();

        int left = y;
        field(canvas, x, left++, width, "Server", app.serverName());
        field(canvas, x, left++, width, "Profile", profile.map(Profile::name).orElse(
                App.count(app.state().profiles().stream().filter(Profile::enabled).count(), "profile")));
        if (usage != null) {
            used(canvas, x, left++, width, usage);
            if (usage.expire() > 0) {
                field(canvas, x, left++, width, "Expires", expiry(usage.expire(), now));
            }
        }
        int other = two ? y : left;
        if (app.running().isPresent()) {
            var running = app.running().get();
            field(canvas, right, other++, width, "Uptime", Units.duration(now - running.since()));
            field(canvas, right, other++, width, "Traffic", "↓ " + Units.bytes(app.totals().down()) + "  ↑ "
                    + Units.bytes(app.totals().up()));
            field(canvas, right, other++, width, "Proxy", "127.0.0.1:" + running.proxyPort() + " (HTTP, SOCKS5)");
        } else {
            field(canvas, right, other++, width, "Proxy", "off");
        }
        boolean tun = app.running().map(r -> r.tun()).orElse(app.state().tun());
        field(canvas, right, other++, width, "System", "TUN " + (tun ? "on" : "off") + ", proxy "
                + (app.state().systemProxy() ? "on" : "off"));
        if (app.news().isPresent()) {
            field(canvas, right, other++, width, "News", "chiddify " + app.news().get() + " is out: 7, then u");
        }
        int graphs = Math.max(left, other) + 1;
        int height = Math.min((area.bottom() - graphs) / 2, 8);
        if (height >= 1) {
            graph(canvas, new Rect(x, graphs, area.width() - 4, height), "Down", app.speed().down(), app.down,
                    canvas.look().accent());
            graph(canvas, new Rect(x, graphs + height, area.width() - 4, height), "Up", app.speed().up(), app.up,
                    canvas.look().good());
        }
    }

    private static void welcome(Canvas canvas, Rect area) {
        int x = area.x() + 3;
        int y = area.y() + 1;
        int width = area.width() - 6;
        canvas.text(x, y, width, "Welcome. chiddify has no servers yet.", canvas.look().strong());
        canvas.text(x, y + 2, width, "Paste a link or a subscription address here,", canvas.look().plain());
        canvas.text(x, y + 3, width, "or press a and type a link or the name of a file.", canvas.look().plain());
        canvas.text(x, y + 5, width, "Links from Hiddify, v2rayN, Clash, sing-box and other apps work.",
                canvas.look().secondary());
        canvas.text(x, y + 6, width, "Press q to quit.", canvas.look().secondary());
    }

    static void field(Canvas canvas, int x, int y, int width, String name, String value) {
        canvas.text(x, y, 9, name, canvas.look().secondary());
        canvas.text(x + 10, y, width - 10, value, canvas.look().plain());
    }

    private static void used(Canvas canvas, int x, int y, int width, Usage usage) {
        if (usage.total() <= 0) {
            field(canvas, x, y, width, "Used", Units.bytes(usage.used()) + (usage.total() == 0 ? ", no limit" : ""));
            return;
        }
        field(canvas, x, y, width, "Used", "");
        int next = canvas.text(x + 10, y, width - 10, Units.bytes(usage.used()) + " / " + Units.bytes(usage.total()),
                canvas.look().plain());
        int bar = Math.min(x + width - next - 2, 12);
        double part = Math.min((double) usage.used() / usage.total(), 1);
        int full = (int) Math.round(part * bar);
        Style style = part > 0.9 ? canvas.look().bad() : part > 0.75 ? canvas.look().warning() : canvas.look().accent();
        if (bar >= 4) {
            next = canvas.text(next + 2, y, bar, "▓".repeat(full), style);
            canvas.text(next, y, bar, "░".repeat(bar - full), canvas.look().secondary());
        }
    }

    static String expiry(long expire, long now) {
        long days = Math.floorDiv(expire - now, 86_400);
        return expire <= now ? "already over" : days == 0 ? "today" : "in " + App.count(days, "day");
    }

    private static void graph(Canvas canvas, Rect area, String name, long speed, History history, Style style) {
        canvas.text(area.x(), area.y(), 9, name, canvas.look().secondary());
        // With one row there is no room below the name.
        int y = area.height() > 1 ? area.y() + 1 : area.y();
        int x = area.height() > 1 ? area.x() : area.x() + 5;
        canvas.text(x, y, 13, Units.bytes(speed) + "/s", canvas.look().plain());
        history.render(canvas, new Rect(area.x() + 18, area.y(), area.width() - 18, area.height()), style);
    }
}
