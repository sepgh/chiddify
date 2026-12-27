package io.github.sepgh.chiddify.ui;

import dev.tamboui.layout.Rect;

/** A cursor in a list, and the part of the list that is visible. Only that part is drawn. */
final class Rows {
    interface Painter {
        void row(int index, Rect area, boolean selected);
    }

    private int cursor;
    private int first;
    private int height = 1;

    int cursor() {
        return cursor;
    }

    void select(int index) {
        cursor = Math.max(index, 0);
    }

    boolean key(String key, int size) {
        int to = switch (key) {
            case "Up", "k" -> cursor - 1;
            case "Down", "j" -> cursor + 1;
            case "PageUp", "Ctrl+u" -> cursor - height;
            case "PageDown", "Ctrl+d" -> cursor + height;
            case "Home", "g" -> 0;
            case "End", "G" -> size - 1;
            default -> Integer.MIN_VALUE;
        };
        if (to == Integer.MIN_VALUE) {
            return false;
        }
        move(to, size);
        return true;
    }

    void scroll(int by, int size) {
        move(cursor + by, size);
    }

    private void move(int to, int size) {
        cursor = Math.clamp(to, 0, Math.max(size - 1, 0));
    }

    /** @param open what a click on the selected row does; a click on another one selects it */
    void render(Canvas canvas, Rect area, int size, Painter painter, Runnable open) {
        render(canvas, area, size, painter, open, () -> { });
    }

    /** @param moved told after a click selected another row */
    void render(Canvas canvas, Rect area, int size, Painter painter, Runnable open, Runnable moved) {
        move(cursor, size);
        height = Math.max(area.height(), 1);
        first = Math.clamp(first, Math.max(cursor - height + 1, 0), cursor);
        first = Math.max(Math.min(first, size - height), 0);
        for (int i = first; i < Math.min(first + height, size); i++) {
            int index = i;
            boolean selected = i == cursor;
            Rect row = new Rect(area.x(), area.y() + i - first, area.width(), 1);
            painter.row(i, row, selected);
            if (selected) {
                canvas.style(row, canvas.look().selected());
                canvas.text(row.x(), row.y(), 1, "▌", canvas.look().accent());
            }
            canvas.onClick(row, () -> {
                if (index == cursor) {
                    open.run();
                } else {
                    cursor = index;
                    moved.run();
                }
            });
        }
    }

    /** Where the visible part is, such as "3 of 42". */
    String position(int size) {
        return size == 0 ? "" : cursor + 1 + " of " + size;
    }
}
