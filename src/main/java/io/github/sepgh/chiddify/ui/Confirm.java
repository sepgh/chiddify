package io.github.sepgh.chiddify.ui;

import dev.tamboui.layout.Rect;

/** Asks before something that cannot be undone. */
record Confirm(App app, String title, String question, Runnable yes) implements Overlay {
    @Override
    public void render(Canvas canvas, Rect area) {
        Rect box = Overlay.centred(area, 64, 6);
        canvas.box(box, title);
        canvas.text(box.x() + 2, box.y() + 1, box.width() - 4, question, canvas.look().plain());
        int x = canvas.text(box.x() + 2, box.y() + 3, 20, "[ y yes ]", canvas.look().bad());
        canvas.onClick(new Rect(box.x() + 2, box.y() + 3, 9, 1), () -> key("y"));
        canvas.text(x + 2, box.y() + 3, 20, "[ n no ]", canvas.look().plain());
        canvas.onClick(new Rect(x + 2, box.y() + 3, 8, 1), () -> key("n"));
    }

    @Override
    public void key(String key) {
        if (key.equals("y")) {
            app.close();
            yes.run();
        } else if (key.equals("n") || key.equals("Esc") || key.equals("q")) {
            app.close();
        }
    }

    @Override
    public String hints() {
        return "y yes · n no";
    }
}
