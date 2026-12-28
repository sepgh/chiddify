package io.github.sepgh.chiddify.ui;

import dev.tamboui.layout.Rect;

/** Asks whether the network still works with TUN. No answer means no. */
record Trial(App app, long end) implements Overlay {
    static final int SECONDS = 15;

    Trial(App app) {
        this(app, System.currentTimeMillis() + SECONDS * 1000L);
    }

    @Override
    public void render(Canvas canvas, Rect area) {
        Rect box = Overlay.centred(area, 64, 8);
        canvas.box(box, "TUN is on");
        int width = box.width() - 4;
        canvas.text(box.x() + 2, box.y() + 1, width, "The traffic of every program goes through chiddify now.",
                canvas.look().plain());
        canvas.text(box.x() + 2, box.y() + 2, width, "Does your network still work? Then keep it.", canvas.look().plain());
        long left = Math.max((end - System.currentTimeMillis() + 999) / 1000, 0);
        canvas.text(box.x() + 2, box.y() + 3, width, "Without an answer it goes off in " + left + " s.", canvas.look().secondary());
        int x = canvas.text(box.x() + 2, box.y() + 5, 20, "[ y keep it ]", canvas.look().good());
        canvas.onClick(new Rect(box.x() + 2, box.y() + 5, 13, 1), () -> key("y"));
        canvas.text(x + 2, box.y() + 5, 20, "[ n turn it off ]", canvas.look().plain());
        canvas.onClick(new Rect(x + 2, box.y() + 5, 17, 1), () -> key("n"));
    }

    @Override
    public void key(String key) {
        if (key.equals("y")) {
            app.endTrial(true);
        } else if (key.equals("n") || key.equals("Esc") || key.equals("q")) {
            app.endTrial(false);
        }
    }

    @Override
    public String hints() {
        return "y keep it · n turn it off";
    }
}
