package io.github.sepgh.chiddify.ui;

import dev.tamboui.layout.Rect;

/** A box above the screen. It gets every key until it closes. */
interface Overlay {
    void render(Canvas canvas, Rect area);

    void key(String key);

    default void paste(String text) {}

    default void scroll(int by) {}

    /** The bottom line while this box is open. */
    String hints();

    static Rect centred(Rect area, int width, int height) {
        int w = Math.min(width, area.width() - 4);
        int h = Math.min(height, area.height() - 2);
        return new Rect(area.x() + (area.width() - w) / 2, area.y() + (area.height() - h) / 2, w, h);
    }
}
