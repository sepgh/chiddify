package io.github.sepgh.chiddify.ui;

import dev.tamboui.layout.Rect;
import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.Units;
import io.github.sepgh.chiddify.core.CoreApi;
import io.github.sepgh.chiddify.core.CoreApi.Connection;
import io.github.sepgh.chiddify.model.Rule;
import io.github.sepgh.chiddify.model.Server;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** What goes through the core now. */
final class ConnectionsScreen implements Screen {
    private final App app;
    private final Rows rows = new Rows();
    private final Field search = new Field("");
    private boolean typing;
    private boolean byTraffic;
    /** What was there when the user stopped the list, or null while it moves. */
    private List<Connection> held;
    private String cursor = "";

    ConnectionsScreen(App app) {
        this.app = app;
    }

    @Override
    public String title() {
        return "Connections";
    }

    @Override
    public String brief() {
        return "Conns";
    }

    private List<Connection> found() {
        String[] words = search.text().toLowerCase(Locale.ROOT).strip().split("\\s+");
        List<Connection> found = new ArrayList<>((held == null ? app.connections() : held).stream().filter(c -> {
            String text = (c.host() + ":" + c.port() + " " + c.program() + " " + through(c)).toLowerCase(Locale.ROOT);
            return List.of(words).stream().allMatch(text::contains);
        }).toList());
        found.sort(byTraffic ? Comparator.comparingLong((Connection c) -> -c.up() - c.down())
                : Comparator.comparing(Connection::start).reversed());
        for (int i = 0; i < found.size(); i++) {
            if (found.get(i).id().equals(cursor)) {
                rows.select(i);
            }
        }
        return found;
    }

    private String through(Connection c) {
        return app.state().server(c.through()).map(Server::name).orElse(c.through());
    }

    private void remember(List<Connection> found) {
        cursor = found.isEmpty() ? "" : found.get(Math.min(rows.cursor(), found.size() - 1)).id();
    }

    @Override
    public List<Action> actions() {
        List<Action> actions = new ArrayList<>();
        List<Connection> found = found();
        if (!found.isEmpty()) {
            Connection c = found.get(Math.min(rows.cursor(), found.size() - 1));
            actions.add(new Action("n", "rule", "Make a rule for this site", () -> RulesScreen.add(app, "direct " + kind(c))));
            actions.add(new Action("d", "close", "Close this connection", () -> close(c.id())));
            actions.add(new Action("D", "close all", "Close all connections", () -> app.open(new Confirm(app, "Close",
                    "Close all connections? Programs usually open them again.", () -> close("")))));
        }
        actions.add(new Action("/", "search", "Search connections", () -> typing = true));
        actions.add(new Action("s", "sort", "Sort connections by age or by traffic", () -> byTraffic = !byTraffic));
        actions.add(new Action("Space", held == null ? "pause" : "go on", "Stop the list of connections, or let it go on",
                () -> held = held == null ? app.connections() : null));
        if (!found.isEmpty()) {
            actions.add(new Action("y", "copy", "Copy the address of this connection", () -> {
                Connection c = found.get(Math.min(rows.cursor(), found.size() - 1));
                app.copy(c.host(), c.host());
            }));
        }
        actions.add(new Action("Esc", "", "Clear the search for connections", this::clear));
        return actions;
    }

    private static String kind(Connection c) {
        try {
            Rule rule = Rule.parse("direct " + c.host());
            return rule.kind() + " " + rule.value();
        } catch (IllegalArgumentException e) {
            return "domain " + c.host();
        }
    }

    private void close(String id) {
        app.work("close", "Closing", () -> {
            var running = app.actions().running().orElseThrow(() -> new Failure("There is no connection"));
            try (CoreApi api = new CoreApi(running.endpoint())) {
                api.closeConnection(id);
            }
            return "Closed";
        });
    }

    private void clear() {
        search.key("End");
        search.key("Ctrl+u");
    }

    @Override
    public boolean typing() {
        return typing;
    }

    @Override
    public boolean key(String key) {
        if (typing && !List.of("Up", "Down", "PageUp", "PageDown").contains(key)) {
            switch (key) {
                case "Enter" -> typing = false;
                case "Esc" -> {
                    typing = false;
                    clear();
                }
                default -> search.key(key);
            }
            return true;
        }
        List<Connection> found = found();
        boolean moved = rows.key(key, found.size());
        if (moved) {
            remember(found);
        }
        return moved;
    }

    @Override
    public void paste(String text) {
        search.insert(text.strip());
    }

    @Override
    public void scroll(int by) {
        List<Connection> found = found();
        rows.scroll(by, found.size());
        remember(found);
    }

    @Override
    public void render(Canvas canvas, Rect area) {
        List<Connection> found = found();
        Look look = canvas.look();
        int end = canvas.right(area.right() - 1, area.y(), area.width() / 2, (held == null ? "" : "paused · ") + "by "
                + (byTraffic ? "traffic" : "age") + " · " + App.count(found.size(), "connection"),
                held == null ? look.secondary() : look.warning());
        int x = area.x() + 1;
        canvas.text(x, area.y(), 1, "/", look.accent());
        canvas.onClick(new Rect(x, area.y(), end - x, 1), () -> typing = true);
        if (typing) {
            search.render(canvas, x + 2, area.y(), end - x - 3);
        } else {
            canvas.text(x + 2, area.y(), end - x - 3, search.text().isEmpty() ? "search" : search.text(),
                    search.text().isEmpty() ? look.secondary() : look.plain());
        }
        canvas.line(area.x(), area.y() + 1, area.width());
        Rect list = new Rect(area.x(), area.y() + 2, area.width(), area.height() - 2);
        if (found.isEmpty()) {
            canvas.text(x + 1, list.y() + 1, area.width() - 4, app.running().isEmpty() ? "Not connected."
                    : search.text().isBlank() ? "Nothing uses the proxy now." : "No connection fits. Esc clears the search.",
                    look.secondary());
            return;
        }
        rows.render(canvas, list, found.size(), (i, row, selected) -> {
            Connection c = found.get(i);
            int y = row.y();
            int right = row.right() - 1;
            int through = right - 40;
            int program = area.width() >= 90 ? through - 16 : through;
            canvas.text(row.x() + 2, y, program - row.x() - 3, c.host() + ":" + c.port()
                    + (c.network().equals("udp") ? " udp" : ""), look.plain());
            if (program < through) {
                canvas.text(program, y, 15, c.program(), look.secondary());
            }
            canvas.text(through, y, 18, through(c), c.through().equals("direct") ? look.good() : look.accent());
            canvas.right(right - 11, y, 10, "↓ " + Units.bytes(c.down()), look.plain());
            canvas.right(right, y, 10, "↑ " + Units.bytes(c.up()), look.plain());
        }, () -> { }, () -> remember(found));
        remember(found);
    }
}
