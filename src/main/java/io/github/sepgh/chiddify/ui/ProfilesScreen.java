package io.github.sepgh.chiddify.ui;

import dev.tamboui.layout.Rect;
import io.github.sepgh.chiddify.Units;
import io.github.sepgh.chiddify.app.Actions;
import io.github.sepgh.chiddify.model.Profile;
import io.github.sepgh.chiddify.model.Usage;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Subscriptions, and the servers that were added by hand. */
final class ProfilesScreen implements Screen {
    private final App app;
    private final Rows rows = new Rows();

    ProfilesScreen(App app) {
        this.app = app;
    }

    @Override
    public String title() {
        return "Profiles";
    }

    private List<Profile> all() {
        return app.state().profiles();
    }

    @Override
    public List<Action> actions() {
        List<Action> actions = new ArrayList<>();
        actions.add(new Action("a", "add", "Add a link, subscription or file", () -> app.askForLink("")));
        if (!all().isEmpty()) {
            Profile p = all().get(Math.min(rows.cursor(), all().size() - 1));
            if (p.subscription()) {
                actions.add(new Action("u", "update", "Update this subscription", () -> app.update(List.of(p))));
            }
            actions.add(new Action("U", "update all", "Update all subscriptions",
                    () -> app.update(Actions.subscriptions(app.state(), false))));
            actions.add(new Action("Enter", "details", "Details of this profile, and what was left out",
                    () -> app.open(new Reader(app, "Profile", details(p)))));
            actions.add(new Action("Space", p.enabled() ? "disable" : "enable", p.enabled() ? "Disable this profile"
                    : "Enable this profile", () -> change("Saving", () -> {
                        app.actions().enable(p, !p.enabled());
                        return (p.enabled() ? "Disabled " : "Enabled ") + p.name();
                    })));
            actions.add(new Action("r", "rename", "Rename this profile", () -> app.open(new Prompt(app, "Rename",
                    "A new name for this profile", p.name(), name -> change("Saving",
                            () -> "Renamed to " + app.actions().rename(p, name))))));
            actions.add(new Action("d", "delete", "Delete this profile", () -> app.open(new Confirm(app, "Delete",
                    "Delete \"" + p.name() + "\" and its " + App.count(p.visible().size(), "server") + "?",
                    () -> change("Deleting", () -> {
                        app.actions().remove(p);
                        return "Deleted " + p.name();
                    })))));
            actions.add(new Action("K", "", "Move this profile up", () -> move(p, -1)));
            actions.add(new Action("J", "", "Move this profile down", () -> move(p, 1)));
        }
        return actions;
    }

    private void change(String label, java.util.function.Supplier<String> work) {
        boolean connected = app.running().isPresent();
        app.work(App.PROFILES, label, () -> {
            String done = work.get();
            return done + (connected && !done.startsWith("Renamed") ? ". Press R to use the new list" : "");
        });
    }

    private void move(Profile profile, int by) {
        int to = rows.cursor() + by;
        if (to >= 0 && to < all().size()) {
            app.work(App.PROFILES, "Saving", () -> {
                app.actions().move(profile, by);
                app.jobs().post(() -> rows.select(to));
                return null;
            });
        }
    }

    static List<String> details(Profile p) {
        List<String> lines = new ArrayList<>(List.of(p.name(), "",
                "Servers    " + p.visible().size() + (p.enabled() ? "" : ", disabled")));
        if (p.subscription()) {
            lines.add("Updated    " + ago(p.updated()));
            if (p.problem() != null) {
                lines.add("Problem    " + p.problem() + " (" + ago(p.checked()) + ")");
            }
        }
        if (p.usage() != null) {
            lines.add("Used       " + usage(p.usage()));
            if (p.usage().expire() > 0) {
                lines.add("Expires    " + HomeScreen.expiry(p.usage().expire(), Instant.now().getEpochSecond()));
            }
        }
        if (p.webPage() != null) {
            lines.add("Web page   " + p.webPage());
        }
        if (p.supportUrl() != null) {
            lines.add("Support    " + p.supportUrl());
        }
        if (!p.rejected().isEmpty()) {
            lines.add("");
            lines.add("Left out at the last update:");
            lines.addAll(App.rejected(p.rejected()));
        }
        return lines;
    }

    private static String usage(Usage usage) {
        return Units.bytes(usage.used()) + (usage.total() > 0 ? " of " + Units.bytes(usage.total()) : "");
    }

    private static String ago(long when) {
        long seconds = Instant.now().getEpochSecond() - when;
        return when <= 0 ? "never" : seconds < 60 ? "just now" : Units.duration(seconds) + " ago";
    }

    @Override
    public boolean key(String key) {
        return rows.key(key, all().size());
    }

    @Override
    public void scroll(int by) {
        rows.scroll(by, all().size());
    }

    @Override
    public void render(Canvas canvas, Rect area) {
        if (all().isEmpty()) {
            canvas.text(area.x() + 2, area.y() + 1, area.width() - 4,
                    "No profiles yet. Press a to add one, or paste a link.", canvas.look().secondary());
            return;
        }
        rows.render(canvas, area, all().size(), (i, row, selected) -> paint(canvas, all().get(i), row), () -> app.key("Enter"));
    }

    private static void paint(Canvas canvas, Profile p, Rect area) {
        Look look = canvas.look();
        int y = area.y();
        int end = area.right() - 1;
        boolean wide = area.width() >= 90;
        int state = end - (wide ? 24 : 14);
        int usage = state - 22;
        int servers = usage - 13;
        int name = area.x() + 4;
        canvas.text(area.x() + 2, y, 1, p.enabled() ? "●" : "○", p.enabled() ? look.good() : look.secondary());
        canvas.text(name, y, servers - name - 1, p.name(), p.enabled() ? look.strong() : look.secondary());
        canvas.text(servers, y, 12, App.count(p.visible().size(), "server"), look.plain());
        if (p.usage() != null) {
            canvas.text(usage, y, 21, usage(p.usage()), look.plain());
        }
        if (!p.enabled()) {
            canvas.text(state, y, end - state, "disabled", look.secondary());
        } else if (p.problem() != null) {
            canvas.text(state, y, end - state, "✕ not updated", look.bad());
        } else if (p.subscription()) {
            canvas.text(state, y, end - state, (wide ? "updated " : "") + ago(p.updated()), look.secondary());
        }
    }
}
