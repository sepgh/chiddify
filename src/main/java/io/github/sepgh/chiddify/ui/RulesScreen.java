package io.github.sepgh.chiddify.ui;

import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;
import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.model.Rule;
import io.github.sepgh.chiddify.store.Rules;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/** The user's own rules, in the order in which they count. The rule for private networks is always the last one. */
final class RulesScreen implements Screen {
    static final String EXAMPLE = """
            # One rule on each line: proxy, direct or block, then what it is for.
            # The first one that fits counts. Rules work in the mode "rule".
            # "off" at the start of a line switches the rule off. Examples:
            #
            # A site and everything below it:
            #direct suffix example.com
            # Only this name:
            #direct domain www.example.com
            # Every name with this in it:
            #block keyword ads
            # Addresses:
            #direct ip 192.0.2.0/24
            # Ports:
            #proxy port 6881-6889
            # A program:
            #direct process firefox
            # A ready-made list: ads, malware, phishing or miners. chiddify downloads it.
            #block list ads
            # The sites and addresses of a country, by its two letters:
            #direct country de

            """;
    private static final String HELP = "Such as: direct example.com, block ads, direct country de, direct process ssh";

    private final App app;
    private final Rows rows = new Rows();

    RulesScreen(App app) {
        this.app = app;
    }

    @Override
    public String title() {
        return "Rules";
    }

    private List<Rule> all() {
        return app.rules().rules();
    }

    @Override
    public List<Action> actions() {
        List<Action> actions = new ArrayList<>();
        int at = rows.cursor();
        actions.add(new Action("n", "new", "Add a rule", () -> add("")));
        if (at < all().size()) {
            Rule rule = all().get(at);
            actions.add(new Action("Enter", "change", "Change this rule", () -> app.open(new Prompt(app, "Change the rule", HELP,
                    rule.toString(), text -> save("Changed", r -> r.with(place(r, at, rule), parse(text)))))));
            actions.add(new Action("Space", rule.on() ? "off" : "on", "Switch this rule on or off",
                    () -> save(rule.on() ? "The rule is off" : "The rule is on",
                            r -> r.with(place(r, at, rule), rule.withOn(!rule.on())))));
            actions.add(new Action("d", "delete", "Delete this rule", () -> app.open(new Confirm(app, "Delete",
                    "Delete \"" + rule + "\"?", () -> save("Deleted", r -> r.without(place(r, at, rule)))))));
            actions.add(new Action("K", "", "Move this rule up", () -> move(rule, at, -1)));
            actions.add(new Action("J", "", "Move this rule down", () -> move(rule, at, 1)));
        } else {
            boolean on = app.settings().bypassLan();
            actions.add(new Action("Space", on ? "off" : "on", "Private networks direct, or through the proxy",
                    () -> app.work(App.SETTINGS, "Saving", () -> {
                        app.actions().set("bypass_lan", on ? "no" : "yes");
                        return (on ? "Private networks go through the proxy" : "Private networks stay direct") + app.waiting();
                    })));
        }
        actions.add(new Action("t", "try", "See which rule an address gets", () -> app.open(new Prompt(app, "Try an address",
                "A site or an address, with a port if it matters: example.com:443", "", this::test))));
        actions.add(new Action("e", "edit", "Edit the rules file in your editor",
                () -> app.aside(new App.Aside.Edit(app.actions().paths().rulesFile(), EXAMPLE))));
        return actions;
    }

    /** Opens the question for a new rule. */
    void add(String text) {
        add(app, text);
    }

    static void add(App app, String text) {
        app.open(new Prompt(app, "New rule", HELP, text, answer -> save(app, "Added",
                r -> r.with(r.entries().size(), parse(answer)))));
    }

    private static Rule parse(String text) {
        try {
            return Rule.parse(text);
        } catch (IllegalArgumentException e) {
            throw new Failure(e.getMessage());
        }
    }

    /** The file may have changed since it was drawn. */
    private static int place(Rules rules, int at, Rule rule) {
        if (at >= rules.entries().size() || !rules.entries().get(at).rule().equals(rule)) {
            throw new Failure("The rules file has changed. Look again");
        }
        return at;
    }

    private void save(String done, UnaryOperator<Rules> change) {
        save(app, done, change);
    }

    private static void save(App app, String done, UnaryOperator<Rules> change) {
        app.work(App.SETTINGS, "Saving", () -> {
            app.actions().rules(change);
            return done + app.waiting();
        });
    }

    private void move(Rule rule, int at, int by) {
        int to = at + by;
        if (to >= 0 && to < all().size()) {
            // The cursor goes along only when the rule has moved.
            app.work(App.SETTINGS, "Saving", () -> {
                app.actions().rules(r -> r.moved(place(r, at, rule), to));
                app.jobs().post(() -> rows.select(to));
                return "Moved" + app.waiting();
            });
        }
    }

    private void test(String text) {
        String host = text.strip().replaceFirst("^[a-z]+://", "").replaceFirst("[/?#].*", "");
        int port = text.startsWith("http://") ? 80 : 443;
        if (host.matches("\\[.*\\](:\\d+)?|[^:]*:\\d{1,5}")) {
            int colon = host.lastIndexOf(':');
            if (!host.endsWith("]")) {
                port = Integer.parseInt(host.substring(colon + 1));
                host = host.substring(0, colon);
            }
            host = host.replaceAll("[\\[\\]]", "");
        }
        String where = host + ", port " + port;
        String mode = app.state().mode().equals("rule") ? "" : " in the mode rule; now the mode is " + app.state().mode();
        for (int i = 0; i < all().size(); i++) {
            if (all().get(i).matches(host, port)) {
                rows.select(i);
                app.notice(where + ": rule " + (i + 1) + ", " + all().get(i) + mode);
                return;
            }
        }
        boolean direct = app.settings().bypassLan() && Rule.privateAddress(host);
        if (direct) {
            rows.select(all().size());
        }
        boolean lists = all().stream().anyMatch(r -> r.on() && r.listed());
        app.notice(where + (direct ? ": private network, direct" : ": no rule fits, so proxy") + mode
                + (lists ? ". The ready-made lists were not looked at" : ""));
    }

    @Override
    public boolean key(String key) {
        return rows.key(key, all().size() + 1);
    }

    @Override
    public void scroll(int by) {
        rows.scroll(by, all().size() + 1);
    }

    @Override
    public void render(Canvas canvas, Rect area) {
        int x = area.x() + 1;
        String mode = app.state().mode();
        canvas.text(x, area.y(), area.width() - 2, mode.equals("rule") ? "The first rule that fits counts. Everything else goes"
                + " through the server." : "Not used now: the mode is " + mode + ". Press m on Home for the mode rule.",
                mode.equals("rule") ? canvas.look().secondary() : canvas.look().warning());
        canvas.line(area.x(), area.y() + 1, area.width());
        rows.render(canvas, new Rect(area.x(), area.y() + 2, area.width(), area.height() - 2), all().size() + 1,
                (i, row, selected) -> {
                    if (i < all().size()) {
                        Rule rule = all().get(i);
                        paint(canvas, row, String.valueOf(i + 1), rule.on(), rule.action(), rule.kind(), rule.value());
                    } else {
                        paint(canvas, row, "", app.settings().bypassLan(), "direct", "", "private networks, such as your router");
                    }
                }, () -> app.key("Enter"));
    }

    private static void paint(Canvas canvas, Rect row, String number, boolean on, String action, String kind, String value) {
        Look look = canvas.look();
        int x = row.x();
        int y = row.y();
        Style colour = !on ? look.secondary() : switch (action) {
            case "block" -> look.bad();
            case "direct" -> look.good();
            default -> look.accent();
        };
        canvas.right(x + 5, y, 3, number, look.secondary());
        canvas.text(x + 7, y, 1, on ? "●" : "○", colour);
        canvas.text(x + 9, y, 7, action, colour);
        canvas.text(x + 17, y, 8, kind, look.secondary());
        canvas.text(x + 26, y, row.width() - 32, value, on ? look.plain() : look.secondary());
        canvas.right(row.right() - 1, y, 4, on ? "" : "off", look.secondary());
    }
}
