package io.github.sepgh.chiddify.ui;

import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;

/** The last few minutes of a number that changes every second, drawn as a graph. */
final class History {
    private static final String BARS = " ▁▂▃▄▅▆▇█";
    private final long[] values = new long[600];
    private int next;

    void add(long value) {
        values[next++ % values.length] = value;
    }

    void clear() {
        java.util.Arrays.fill(values, 0);
        next = 0;
    }

    /** The newest value is on the right, and the highest visible one fills the height. */
    void render(Canvas canvas, Rect area, Style style) {
        int width = Math.min(area.width(), values.length);
        long highest = 1;
        for (int i = 1; i <= width; i++) {
            highest = Math.max(highest, back(i));
        }
        int steps = area.height() * 8;
        for (int y = 0; y < area.height(); y++) {
            StringBuilder line = new StringBuilder();
            for (int i = width; i >= 1; i--) {
                long value = back(i);
                int filled = value == 0 ? 1 : (int) Math.max(Math.round((double) value / highest * steps), 1);
                line.append(BARS.charAt(Math.clamp(filled - (area.height() - 1 - y) * 8L, 0, 8)));
            }
            canvas.text(area.right() - width, area.y() + y, width, line.toString(), style);
        }
    }

    private long back(int by) {
        return by > next ? 0 : values[(next - by) % values.length];
    }
}
