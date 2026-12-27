package io.github.sepgh.chiddify.ui;

import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;
import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.Text;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What the core writes. Read only after somebody looked at this screen. */
final class LogsScreen implements Screen {
    private static final int MOST = 2000;
    private static final Pattern LEVEL = Pattern.compile(
            "^(?:[0-9/]+ [0-9:.]+ \\[)?(TRACE|DEBUG|INFO|WARN|ERROR|FATAL|PANIC)(?:ING)?\\b.*", Pattern.CASE_INSENSITIVE);
    private static final List<String> LEVELS = List.of("all", "warnings", "errors");

    private final App app;
    private final Rows rows = new Rows();
    private final Field search = new Field("");
    private final List<String> lines = new ArrayList<>();
    private List<String> held;
    private boolean typing;
    private boolean started;
    /** Whether the newest line stays in view. */
    private boolean follows = true;
    private int level;

    LogsScreen(App app) {
        this.app = app;
    }

    @Override
    public String title() {
        return "Logs";
    }

    @Override
    public void shown() {
        if (!started) {
            started = true;
            app.jobs().start(this::follow);
        }
    }

    /** Lines come in groups, so a core that writes a lot does not make the interface draw all the time. */
    private void follow() {
        String problem;
        try {
            Process journal = new ProcessBuilder(app.actions().service(false).logCommand(true, 500))
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            Runtime.getRuntime().addShutdownHook(new Thread(journal::destroy));
            try (BufferedReader reader = journal.inputReader(StandardCharsets.UTF_8)) {
                List<String> group = new ArrayList<>();
                for (String line; (line = reader.readLine()) != null;) {
                    group.add(clean(line));
                    if (!reader.ready() || group.size() >= 500) {
                        List<String> ready = List.copyOf(group);
                        group.clear();
                        app.jobs().post(() -> add(ready));
                        Thread.sleep(100);
                    }
                }
            }
            problem = "The log ended";
        } catch (IOException | Failure e) {
            problem = "Cannot read the log: " + e.getMessage();
        } catch (InterruptedException e) {
            return;
        }
        String last = problem;
        app.jobs().post(() -> {
            started = false;
            app.problem(last);
        });
    }

    /** Servers can put any text into the core's messages. */
    static String clean(String line) {
        return Text.clean(line.replaceAll("\u001b\\[[0-9;]*m", ""));
    }

    void add(List<String> more) {
        lines.addAll(more);
        if (lines.size() > MOST) {
            lines.subList(0, lines.size() - MOST).clear();
        }
    }

    private static int level(String line) {
        Matcher matcher = LEVEL.matcher(line);
        return !matcher.matches() ? 0 : switch (matcher.group(1).toUpperCase(Locale.ROOT)) {
            case "WARN" -> 1;
            case "ERROR", "FATAL", "PANIC" -> 2;
            default -> 0;
        };
    }

    private List<String> found() {
        String[] words = search.text().toLowerCase(Locale.ROOT).strip().split("\\s+");
        List<String> found = (held == null ? lines : held).stream().filter(l -> level(l) >= level).filter(l -> {
            String text = l.toLowerCase(Locale.ROOT);
            return List.of(words).stream().allMatch(text::contains);
        }).toList();
        if (follows && held == null) {
            rows.select(Math.max(found.size() - 1, 0));
        }
        return found;
    }

    @Override
    public List<Action> actions() {
        List<Action> actions = new ArrayList<>();
        List<String> found = found();
        if (!found.isEmpty()) {
            String line = found.get(Math.min(rows.cursor(), found.size() - 1));
            actions.add(new Action("Enter", "whole line", "Show the whole line", () -> app.open(new Reader(app, "Log", List.of(line)))));
            actions.add(new Action("y", "copy", "Copy this line", () -> app.copy(line, "the line")));
            actions.add(new Action("Y", "copy all", "Copy all lines that are shown",
                    () -> app.copy(String.join("\n", found) + "\n", App.count(found.size(), "line"))));
        }
        actions.add(new Action("v", "level", "Show all lines, warnings or errors", () -> level = (level + 1) % LEVELS.size()));
        actions.add(new Action("/", "search", "Search the log", () -> typing = true));
        actions.add(new Action("Space", held == null ? "pause" : "go on", "Stop the log, or let it go on",
                () -> held = held == null ? List.copyOf(lines) : null));
        actions.add(new Action("Esc", "", "Clear the search in the log", this::clear));
        return actions;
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
        int size = found().size();
        boolean moved = rows.key(key, size);
        if (moved) {
            follows = rows.cursor() >= size - 1;
        }
        return moved;
    }

    @Override
    public void paste(String text) {
        search.insert(text.strip());
    }

    @Override
    public void scroll(int by) {
        int size = found().size();
        rows.scroll(by, size);
        follows = rows.cursor() >= size - 1;
    }

    @Override
    public void render(Canvas canvas, Rect area) {
        List<String> found = found();
        Look look = canvas.look();
        int end = canvas.right(area.right() - 1, area.y(), area.width() / 2, (held == null ? "" : "paused · ")
                + LEVELS.get(level) + " · " + App.count(found.size(), "line"), held == null ? look.secondary() : look.warning());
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
            canvas.text(x + 1, list.y() + 1, area.width() - 4, "No lines. The core writes messages from the level \""
                    + app.settings().logLevel() + "\" on; Settings can change it.", look.secondary());
            return;
        }
        rows.render(canvas, list, found.size(), (i, row, selected) -> {
            String line = found.get(i);
            Style style = switch (level(line)) {
                case 2 -> look.bad();
                case 1 -> look.warning();
                default -> look.plain();
            };
            canvas.text(row.x() + 2, row.y(), row.width() - 3, line, style);
        }, () -> app.key("Enter"), () -> follows = rows.cursor() >= found.size() - 1);
    }
}
