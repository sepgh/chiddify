package io.github.sepgh.chiddify.ui;

import dev.tamboui.layout.Rect;
import java.util.List;
import java.util.Locale;

/** Finds and runs any action by a part of its name. */
final class Palette implements Overlay {
    private final App app;
    private final List<Action> all;
    private final Field query = new Field("");
    private final Rows rows = new Rows();

    Palette(App app, List<Action> all) {
        this.app = app;
        this.all = all;
    }

    private List<Action> found() {
        String[] words = query.text().toLowerCase(Locale.ROOT).strip().split("\\s+");
        return all.stream().filter(a -> List.of(words).stream().allMatch(a.name().toLowerCase(Locale.ROOT)::contains)).toList();
    }

    @Override
    public void render(Canvas canvas, Rect area) {
        Rect box = Overlay.centred(area, 60, Math.min(all.size() + 4, 18));
        canvas.box(box, "Commands");
        canvas.text(box.x() + 2, box.y() + 1, 2, ":", canvas.look().accent());
        query.render(canvas, box.x() + 4, box.y() + 1, box.width() - 6);
        canvas.line(box.x() + 1, box.y() + 2, box.width() - 2);
        List<Action> found = found();
        rows.render(canvas, new Rect(box.x() + 1, box.y() + 3, box.width() - 2, box.height() - 4), found.size(),
                (i, row, selected) -> {
                    canvas.text(row.x() + 2, row.y(), row.width() - 12, found.get(i).name(), canvas.look().plain());
                    canvas.right(row.right() - 1, row.y(), 8, found.get(i).key(), canvas.look().secondary());
                }, () -> key("Enter"));
    }

    @Override
    public void key(String key) {
        List<Action> found = found();
        if (key.equals("Esc")) {
            app.close();
        } else if (key.equals("Enter")) {
            if (!found.isEmpty()) {
                app.close();
                found.get(Math.min(rows.cursor(), found.size() - 1)).run().run();
            }
        } else if (key.length() > 1 && rows.key(key, found.size())) {
            return;
        } else if (query.key(key)) {
            rows.select(0);
        }
    }

    @Override
    public void paste(String text) {
        query.insert(text.strip());
    }

    @Override
    public void scroll(int by) {
        rows.scroll(by, found().size());
    }

    @Override
    public String hints() {
        return "↑↓ choose · Enter run · Esc close";
    }
}
