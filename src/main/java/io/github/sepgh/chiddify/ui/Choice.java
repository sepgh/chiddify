package io.github.sepgh.chiddify.ui;

import dev.tamboui.layout.Rect;
import java.util.List;

/** Picks one of a few things. */
final class Choice implements Overlay {
    /** @param about a few words next to the name */
    record Option(String name, String about, Runnable run) {}

    private final App app;
    private final String title;
    private final List<Option> options;
    private final Rows rows = new Rows();

    /** @param current the index where the cursor starts */
    Choice(App app, String title, List<Option> options, int current) {
        this.app = app;
        this.title = title;
        this.options = options;
        rows.select(current);
    }

    @Override
    public void render(Canvas canvas, Rect area) {
        Rect box = Overlay.centred(area, 64, options.size() + 2);
        canvas.box(box, title);
        rows.render(canvas, new Rect(box.x() + 1, box.y() + 1, box.width() - 2, box.height() - 2), options.size(),
                (i, row, selected) -> {
                    canvas.text(row.x() + 2, row.y(), 20, options.get(i).name(), canvas.look().plain());
                    canvas.text(row.x() + 23, row.y(), row.width() - 24, options.get(i).about(), canvas.look().secondary());
                }, () -> key("Enter"));
    }

    @Override
    public void key(String key) {
        if (key.equals("Enter")) {
            app.close();
            options.get(rows.cursor()).run().run();
        } else if (key.equals("Esc") || key.equals("q")) {
            app.close();
        } else {
            rows.key(key, options.size());
        }
    }

    @Override
    public void scroll(int by) {
        rows.scroll(by, options.size());
    }

    @Override
    public String hints() {
        return "↑↓ choose · Enter use · Esc close";
    }
}
