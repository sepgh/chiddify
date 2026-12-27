package io.github.sepgh.chiddify.ui;

import dev.tamboui.layout.Rect;
import java.util.function.Consumer;

/** Asks for one line of text. */
final class Prompt implements Overlay {
    private final App app;
    private final String title;
    private final String help;
    private final Field field;
    private final Consumer<String> done;

    Prompt(App app, String title, String help, String text, Consumer<String> done) {
        this.app = app;
        this.title = title;
        this.help = help;
        this.field = new Field(text);
        this.done = done;
    }

    @Override
    public void render(Canvas canvas, Rect area) {
        Rect box = Overlay.centred(area, 76, 6);
        canvas.box(box, title);
        canvas.text(box.x() + 2, box.y() + 1, box.width() - 4, help, canvas.look().secondary());
        canvas.text(box.x() + 2, box.y() + 3, 2, "›", canvas.look().accent());
        field.render(canvas, box.x() + 4, box.y() + 3, box.width() - 6);
    }

    @Override
    public void key(String key) {
        if (key.equals("Esc")) {
            app.close();
        } else if (key.equals("Enter")) {
            if (!field.text().isBlank()) {
                app.close();
                done.accept(field.text());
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
