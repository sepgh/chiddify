package io.github.sepgh.chiddify.ui;

import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;
import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.app.Actions;
import io.github.sepgh.chiddify.model.Profile;
import io.github.sepgh.chiddify.model.Server;
import io.github.sepgh.chiddify.model.State;
import io.github.sepgh.chiddify.share.Qr;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;

/** Finds, tests and chooses servers. */
final class ServersScreen implements Screen {
    private enum Sort { ADDED, NAME, DELAY }

    /** @param server null for the entry that chooses the fastest one */
    private record Row(Server server, Profile profile) {
        String id() {
            return server == null ? State.AUTO : server.id();
        }
    }

    private record Made(State state, String search, Sort sort, String only, int measured) {
        List<Object> rest() {
            return List.of(search, sort, only, measured);
        }
    }

    private Made made;
    private List<Row> list = List.of();
    private final App app;
    private final Rows rows = new Rows();
    private final Field search = new Field("");
    private boolean typing;
    private Sort sort = Sort.ADDED;
    /** The only profile to show, or "" for all. */
    private String only = "";
    private String cursor;

    ServersScreen(App app) {
        this.app = app;
    }

    @Override
    public String title() {
        return "Servers";
    }

    /** Every key and every picture asks for the list, so it is only made again when something in it changed. */
    private List<Row> found() {
        Made now = new Made(app.state(), search.text(), sort, only, sort == Sort.DELAY ? app.measured() : 0);
        if (made == null || made.state() != now.state() || !made.rest().equals(now.rest())) {
            list = make();
            made = now;
        }
        return list;
    }

    private List<Row> make() {
        List<Row> found = new ArrayList<>();
        String[] words = search.text().toLowerCase(Locale.ROOT).strip().split("\\s+");
        for (Profile profile : app.state().profiles()) {
            if (!profile.enabled() || !(only.isEmpty() || only.equals(profile.id()))) {
                continue;
            }
            for (Server server : profile.visible()) {
                String text = (server.name() + " " + server.type() + " " + server.transport() + " " + profile.name())
                        .toLowerCase(Locale.ROOT);
                if (List.of(words).stream().allMatch(text::contains)) {
                    found.add(new Row(server, profile));
                }
            }
        }
        Comparator<Row> order = Comparator.comparing(r -> !r.server().favourite());
        switch (sort) {
            case NAME -> order = order.thenComparing(r -> r.server().name(), String.CASE_INSENSITIVE_ORDER);
            case DELAY -> order = order.thenComparingLong(r -> app.delay(r.id())
                    .map(d -> d.orElse(Long.MAX_VALUE - 1)).orElse(Long.MAX_VALUE));
            default -> { }
        }
        found.sort(order);
        if (search.text().isBlank() && !found.isEmpty()) {
            found.addFirst(new Row(null, null));
        }
        return found;
    }

    /** The cursor stays on its server when the list changes order. */
    private List<Row> follow() {
        List<Row> found = found();
        if (cursor == null) {
            cursor = app.state().selected();
        }
        for (int i = 0; i < found.size(); i++) {
            if (found.get(i).id().equals(cursor)) {
                rows.select(i);
                return found;
            }
        }
        remember(found);
        return found;
    }

    private void remember(List<Row> found) {
        if (!found.isEmpty()) {
            cursor = found.get(Math.min(rows.cursor(), found.size() - 1)).id();
        }
    }

    private Row selected() {
        List<Row> found = follow();
        return found.isEmpty() ? null : found.get(Math.min(rows.cursor(), found.size() - 1));
    }

    @Override
    public List<Action> actions() {
        List<Action> all = new ArrayList<>();
        Row row = selected();
        if (row != null) {
            all.add(new Action("Enter", "use", "Use this server", () -> app.use(row.id())));
            all.add(new Action("t", "test", "Test this server", () -> app.test(row.server() == null ? listed() : List.of(row.server()))));
            all.add(new Action("T", "test all", "Test all servers in the list", () -> app.test(listed())));
        }
        all.add(new Action("/", "search", "Search servers", () -> typing = true));
        all.add(new Action("s", "sort", "Sort by order, name or delay", () -> sort = Sort.values()[(sort.ordinal() + 1) % 3]));
        if (row != null && row.server() != null) {
            Server server = row.server();
            all.add(new Action("f", "star", server.favourite() ? "Remove the star" : "Star this server, to keep it on top",
                    () -> app.work(App.PROFILES, "Saving", () -> {
                        app.actions().favourite(server, !server.favourite());
                        return null;
                    })));
            all.add(new Action("i", "info", "Details of this server", () -> app.open(new Reader(app, "Server", details(row)))));
            all.add(new Action("y", "copy", "Copy the link of this server, for other apps", () -> app.work(App.PROFILES,
                    "Making the link", () -> {
                        String link = link(server);
                        app.jobs().post(() -> app.copy(link, "the link. It works like a password"));
                        return null;
                    })));
            all.add(new Action("Q", "", "Show this server as a QR code", () -> app.work(App.PROFILES, "Making the code", () -> {
                List<String> code = Qr.lines(link(server)).orElseThrow(() -> new Failure("The link is too long for a QR code"));
                app.jobs().post(() -> app.openLater(new QrCode(app, server.name(), code)));
                return null;
            })));
            all.add(new Action("e", "", "Change this server in your editor",
                    () -> app.aside(new App.Aside.Command(List.of("edit", server.id())))));
            if (row.profile().id().equals(Actions.LOCAL)) {
                all.add(new Action("d", "", "Delete this server", () -> app.open(new Confirm(app, "Delete",
                        "Delete \"" + server.name() + "\"?", () -> app.work(App.PROFILES, "Deleting", () -> {
                            app.actions().delete(server);
                            return "Deleted " + server.name();
                        })))));
            }
        }
        all.add(new Action("p", "profile", "Show the servers of one profile", this::nextProfile));
        all.add(new Action("Esc", "", "End the test, or clear the search", this::back));
        return all;
    }

    private String link(Server server) {
        return app.actions().link(server).orElseThrow(() -> new Failure(
                "No link can describe this server completely. This can: chiddify share --json"));
    }

    private List<Server> listed() {
        return found().stream().filter(r -> r.server() != null).map(Row::server).toList();
    }

    private void nextProfile() {
        List<String> ids = new ArrayList<>(List.of(""));
        app.state().profiles().stream().filter(Profile::enabled).forEach(p -> ids.add(p.id()));
        only = ids.get((ids.indexOf(only) + 1) % ids.size());
    }

    private void back() {
        if (app.testing()) {
            app.endTest();
        } else if (!search.text().isEmpty()) {
            search.key("End");
            search.key("Ctrl+u");
        } else {
            only = "";
        }
    }

    private List<String> details(Row row) {
        Server s = row.server();
        List<String> lines = new ArrayList<>(List.of(s.name(), "", "Type       " + s.type() + " " + s.transport(),
                "Address    " + s.host() + ":" + s.port(), "Profile    " + row.profile().name(), "Id         " + s.id()));
        lines.add("Delay      " + app.delay(s.id()).map(d -> d.isPresent() ? d.getAsLong() + " ms" : "no answer").orElse("not tested"));
        app.state().server(s.detour() == null ? "" : s.detour()).ifPresent(d -> lines.add("Through    " + d.name()));
        return lines;
    }

    @Override
    public boolean key(String key) {
        if (typing) {
            switch (key) {
                case "Enter" -> typing = false;
                case "Esc" -> {
                    typing = false;
                    back();
                }
                case "Up", "Down", "PageUp", "PageDown" -> move(key);
                default -> {
                    search.key(key);
                    rows.select(0);
                    remember(found());
                }
            }
            return true;
        }
        return move(key);
    }

    private boolean move(String key) {
        List<Row> found = follow();
        boolean moved = rows.key(key, found.size());
        if (moved) {
            remember(found);
        }
        return moved;
    }

    @Override
    public boolean typing() {
        return typing;
    }

    @Override
    public void paste(String text) {
        search.insert(text.strip());
        rows.select(0);
        remember(found());
    }

    @Override
    public void scroll(int by) {
        List<Row> found = follow();
        rows.scroll(by, found.size());
        remember(found);
    }

    @Override
    public void render(Canvas canvas, Rect area) {
        // A disabled or removed profile cannot be the only one.
        if (!only.isEmpty() && app.state().profiles().stream().noneMatch(p -> p.id().equals(only) && p.enabled())) {
            only = "";
        }
        List<Row> found = follow();
        int x = area.x() + 1;
        String profile = app.state().profiles().stream().filter(p -> p.id().equals(only)).map(Profile::name).findFirst()
                .orElse("all profiles");
        long servers = found.stream().filter(r -> r.server() != null).count();
        int end = canvas.right(area.right() - 1, area.y(), area.width() / 2, profile + " · by "
                + (sort == Sort.ADDED ? "order" : sort.name().toLowerCase(Locale.ROOT)) + " · " + App.count(servers, "server"),
                canvas.look().secondary());
        canvas.text(x, area.y(), 1, "/", canvas.look().accent());
        canvas.onClick(new Rect(x, area.y(), end - x, 1), () -> typing = true);
        if (typing) {
            search.render(canvas, x + 2, area.y(), end - x - 3);
        } else {
            canvas.text(x + 2, area.y(), end - x - 3, search.text().isEmpty() ? "search" : search.text(),
                    search.text().isEmpty() ? canvas.look().secondary() : canvas.look().plain());
        }
        canvas.line(area.x(), area.y() + 1, area.width());
        Rect list = new Rect(area.x(), area.y() + 2, area.width(), area.height() - 2);
        if (found.isEmpty()) {
            canvas.text(x + 1, list.y() + 1, area.width() - 4, search.text().isBlank()
                    ? "No servers yet. Press a to add some, or paste a link." : "No server fits. Esc clears the search.",
                    canvas.look().secondary());
            return;
        }
        rows.render(canvas, list, found.size(), (i, row, selected) -> paint(canvas, found.get(i), row), this::openSelected,
                () -> remember(found));
        remember(found);
    }

    private void openSelected() {
        Row row = selected();
        if (row != null) {
            app.use(row.id());
        }
    }

    /** The columns keep their places whatever characters a name has. */
    private void paint(Canvas canvas, Row row, Rect area) {
        Look look = canvas.look();
        int y = area.y();
        boolean chosen = row.id().equals(app.state().selected());
        boolean active = !app.current().isEmpty() && row.id().equals(app.current());
        int end = area.right() - 1;
        int mark = end - 7;
        int delay = mark - 14;
        boolean wide = area.width() >= 90;
        int profile = wide ? delay - 18 : delay;
        int type = profile - 24;
        int name = area.x() + 4;
        canvas.text(area.x() + 2, y, 1, row.server() == null ? "↯" : row.server().favourite() ? "★" : "", look.warning());
        if (row.server() == null) {
            canvas.text(name, y, mark - name, "Fastest server", look.strong());
        } else {
            Server s = row.server();
            canvas.text(name, y, type - name - 1, s.name(), chosen ? look.strong() : look.plain());
            canvas.text(type, y, 23, s.type() + " " + s.transport(), look.secondary());
            if (wide) {
                canvas.text(profile, y, 17, row.profile().name(), look.secondary());
            }
            delay(canvas, row.id(), delay, y);
        }
        canvas.text(mark, y, 8, active ? "active" : chosen ? "chosen" : "", active ? look.good() : look.secondary());
    }

    private void delay(Canvas canvas, String id, int x, int y) {
        Look look = canvas.look();
        if (app.testing(id)) {
            canvas.right(x + 8, y, 8, "…", look.secondary());
            return;
        }
        app.delay(id).ifPresent(d -> {
            OptionalLong value = d;
            if (value.isEmpty()) {
                canvas.right(x + 10, y, 10, "no reply ✕", look.bad());
                return;
            }
            long ms = value.getAsLong();
            Style style = ms < 300 ? look.good() : ms < 800 ? look.warning() : look.bad();
            canvas.right(x + 8, y, 8, ms + " ms", style);
            canvas.text(x + 9, y, 1, ms < 150 ? "▂" : ms < 300 ? "▃" : ms < 800 ? "▅" : "█", style);
        });
    }
}
