package io.github.sepgh.chiddify.ui;

import dev.tamboui.layout.Rect;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Asks for one line of text. */
final class Prompt implements Overlay {
    private final App app;
    private final String title;
    private final String help;
    private final Field field;
    private final Consumer<String> done;
    private String problem = "";

    Prompt(App app, String title, String help, String text, Consumer<String> done) {
        this.app = app;
        this.title = title;
        this.help = help;
        this.field = new Field(text);
        this.done = done;
    }

    /** Shows why the last answer did not work. */
    void failed(String why) {
        problem = why;
    }

    @Override
    public void render(Canvas canvas, Rect area) {
        List<String> lines = new ArrayList<>();
        if (!problem.isEmpty()) {
            Reader.wrap("✕ " + problem, Math.min(76, area.width() - 4) - 4, lines);
        }
        Rect box = Overlay.centred(area, 76, 6 + (lines.isEmpty() ? 0 : lines.size() + 1));
        canvas.box(box, title);
        canvas.text(box.x() + 2, box.y() + 1, box.width() - 4, help, canvas.look().secondary());
        canvas.text(box.x() + 2, box.y() + 3, 2, "›", canvas.look().accent());
        field.render(canvas, box.x() + 4, box.y() + 3, box.width() - 6);
        for (int i = 0; i < lines.size() && box.y() + 5 + i < box.bottom() - 1; i++) {
            canvas.text(box.x() + 2, box.y() + 5 + i, box.width() - 4, lines.get(i), canvas.look().bad());
        }
    }

    @Override
    public void key(String key) {
        if (key.equals("Esc")) {
            app.close();
        } else if (key.equals("Enter")) {
            if (!field.text().isBlank()) {
                app.close();
                problem = "";
                app.answer(this, () -> done.accept(field.text()));
            }
        } else {
            field.key(key);
        }
    }

    @Override
    public void paste(String text) {
        field.insert(text.strip());
    }

    @Override
    public String hints() {
        return "Enter ok · Esc cancel";
    }
}
