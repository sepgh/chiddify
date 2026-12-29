package io.github.sepgh.chiddify.ui;

import dev.tamboui.layout.Rect;
import io.github.sepgh.chiddify.Version;
import io.github.sepgh.chiddify.store.Dns;
import io.github.sepgh.chiddify.store.Settings;
import java.util.ArrayList;
import java.util.List;

/** The settings file, and chiddify itself. */
final class SettingsScreen implements Screen {
    static final String EXAMPLE = """
            # Lines of name = value. The names and what they do are in the settings screen and in the documentation.
            """;

    private record Entry(String name, String title, String help) {}

    private static final List<Entry> ENTRIES = List.of(
            new Entry("port", "Proxy port", "Programs use this port for HTTP and SOCKS5, from 1024 to 65535"),
            new Entry("allow_lan", "Allow other devices", "Lets devices in your network use the proxy, without a password"),
            new Entry("bypass_lan", "Private networks direct", "Your router and devices at home are not reached through the server"),
            new Entry("ipv6", "IPv6 in TUN", "Programs hear of IPv6 addresses. Only for servers that have IPv6"),
            new Entry("at_boot", "Connect at boot", "Needs the system service: chiddify service install"),
            new Entry("auto_update", "Update subscriptions", "In the background, as often as the provider says, or every 12 hours"),
            new Entry("check_updates", "Look for new versions", "Once a day. chiddify only tells you; it never installs by itself"),
            new Entry("fragment", "Split TLS starts", "For networks that cut connections: records, or packets when that is not enough"),
            new Entry("plain_icons", "Plain icons", "Only letters and signs that every font has"),
            new Entry("remote_dns", "DNS through the server", "Who looks up the names of sites that go through the server"),
            new Entry("direct_dns", "DNS for direct traffic", "Who looks up all other names, and those of your servers"),
            new Entry("test_url", "Test address", "Delay tests open this page through each server. It must be https"),
            new Entry("log_level", "Log level", "debug writes the most, error the least"));

    private final App app;
    private final Rows rows = new Rows();

    SettingsScreen(App app) {
        this.app = app;
    }

    @Override
    public String title() {
        return "Settings";
    }

    @Override
    public String brief() {
        return "Set";
    }

    @Override
    public List<Action> actions() {
        List<Action> actions = new ArrayList<>();
        Entry entry = ENTRIES.get(Math.min(rows.cursor(), ENTRIES.size() - 1));
        actions.add(new Action("Enter", "change", "Change this setting", () -> change(entry)));
        actions.add(new Action("x", "default", "Set this setting back to its default",
                () -> set(entry, Settings.DEFAULT.values().get(entry.name()))));
        actions.add(new Action("e", "edit file", "Edit the settings file in your editor",
                () -> app.aside(new App.Aside.Edit(app.actions().paths().settingsFile(), EXAMPLE))));
        actions.add(new Action("u", "update", "Look for a new version of chiddify, and install it",
                () -> app.aside(new App.Aside.Command(List.of("update")))));
        actions.add(new Action("c", "check", "Look for problems", () -> app.report("Looking for problems", "doctor")));
        return actions;
    }

    private void change(Entry entry) {
        String value = app.settings().values().get(entry.name());
        if (value.equals("yes") || value.equals("no")) {
            set(entry, value.equals("yes") ? "no" : "yes");
        } else if (entry.name().equals("log_level")) {
            set(entry, Settings.LEVELS.get((Settings.LEVELS.indexOf(value) + 1) % Settings.LEVELS.size()));
        } else if (entry.name().equals("fragment")) {
            set(entry, Settings.FRAGMENTS.get((Settings.FRAGMENTS.indexOf(value) + 1) % Settings.FRAGMENTS.size()));
        } else if (entry.name().endsWith("_dns")) {
            chooseDns(entry, value);
        } else {
            type(entry, entry.help(), value);
        }
    }

    private void type(Entry entry, String help, String value) {
        app.open(new Prompt(app, entry.title(), help, value, text -> set(entry, text.strip())));
    }

    private void chooseDns(Entry entry, String value) {
        List<Choice.Option> options = new ArrayList<>();
        List<String> values = new ArrayList<>();
        if (entry.name().equals("direct_dns")) {
            values.add("system");
            options.add(new Choice.Option("This computer's", "what your network says", () -> set(entry, "system")));
        }
        for (Dns dns : Dns.ALL) {
            values.add(dns.id());
            options.add(new Choice.Option(dns.title(), dns.address() + ", " + dns.about(), () -> set(entry, dns.id())));
        }
        boolean own = !values.contains(value);
        options.add(new Choice.Option("Another address", own ? "now " + value : "type it",
                () -> type(entry, "The IP address of a DNS server", own ? value : "")));
        app.open(new Choice(app, entry.title(), options, own ? options.size() - 1 : values.indexOf(value)));
    }

    private void set(Entry entry, String value) {
        app.work(App.SETTINGS, "Saving", () -> {
            app.actions().set(entry.name(), value);
            return entry.title() + ": " + value + app.waiting();
        });
    }

    @Override
    public boolean key(String key) {
        return rows.key(key, ENTRIES.size());
    }

    @Override
    public void scroll(int by) {
        rows.scroll(by, ENTRIES.size());
    }

    @Override
    public void render(Canvas canvas, Rect area) {
        Look look = canvas.look();
        int height = Math.min(ENTRIES.size(), area.height() - 3);
        rows.render(canvas, new Rect(area.x(), area.y(), area.width(), height), ENTRIES.size(), (i, row, selected) -> {
            Entry entry = ENTRIES.get(i);
            String value = app.settings().values().get(entry.name());
            canvas.text(row.x() + 2, row.y(), 25, entry.title(), look.plain());
            boolean changed = !value.equals(Settings.DEFAULT.values().get(entry.name()));
            canvas.text(row.x() + 28, row.y(), row.width() - 40, value, changed ? look.accent() : look.secondary());
            canvas.right(row.right() - 1, row.y(), 9, changed ? "changed" : "", look.secondary());
        }, () -> app.key("Enter"));
        int y = area.y() + height;
        canvas.line(area.x(), y, area.width());
        canvas.text(area.x() + 2, y + 1, area.width() - 4, ENTRIES.get(rows.cursor()).help(), look.secondary());
        if (y + 3 < area.bottom()) {
            canvas.text(area.x() + 2, y + 3, area.width() - 4, "chiddify " + Version.CURRENT + " with hiddify-core "
                    + Version.CORE, look.secondary());
        }
    }
}
