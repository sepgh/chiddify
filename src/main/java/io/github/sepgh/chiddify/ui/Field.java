package io.github.sepgh.chiddify.ui;

import dev.tamboui.style.Style;
import dev.tamboui.text.CharWidth;
import io.github.sepgh.chiddify.Text;

/** A line of text that the user edits. */
final class Field {
    private String text;
    private int cursor;

    Field(String text) {
        this.text = text;
        this.cursor = text.length();
    }

    String text() {
        return text;
    }

    void insert(String more) {
        text = text.substring(0, cursor) + more + text.substring(cursor);
        cursor += more.length();
    }

    boolean key(String key) {
        switch (key) {
            case "Backspace" -> {
                if (cursor > 0) {
                    int from = text.offsetByCodePoints(cursor, -1);
                    text = text.substring(0, from) + text.substring(cursor);
                    cursor = from;
                }
            }
            case "Delete" -> {
                if (cursor < text.length()) {
                    text = text.substring(0, cursor) + text.substring(text.offsetByCodePoints(cursor, 1));
                }
            }
            case "Left" -> cursor = cursor > 0 ? text.offsetByCodePoints(cursor, -1) : 0;
            case "Right" -> cursor = cursor < text.length() ? text.offsetByCodePoints(cursor, 1) : cursor;
            case "Home", "Ctrl+a" -> cursor = 0;
            case "End", "Ctrl+e" -> cursor = text.length();
            case "Ctrl+u" -> {
                text = text.substring(cursor);
                cursor = 0;
            }
            case "Space" -> insert(" ");
            default -> {
                if (key.codePointCount(0, key.length()) != 1) {
                    return false;
                }
                insert(key);
            }
        }
        return true;
    }

    /** Draws the part around the cursor. Pasted text can have many lines, and is shown as one. */
    void render(Canvas canvas, int x, int y, int width) {
        Style style = canvas.look().plain();
        String before = shown(text.substring(Math.max(cursor - 2000, 0), cursor));
        String after = shown(text.substring(cursor, Math.min(cursor + 2000, text.length())));
        if (CharWidth.of(before) > width - 1) {
            before = "…" + CharWidth.substringByWidthFromEnd(before, width - 2);
        }
        int at = canvas.text(x, y, width, before, style);
        String under = after.isEmpty() ? " " : after.substring(0, after.offsetByCodePoints(0, 1));
        int next = canvas.text(at, y, x + width - at, under, style.reversed());
        if (!after.isEmpty()) {
            canvas.text(next, y, x + width - next, after.substring(under.length()), style);
        }
    }

    private static String shown(String part) {
        StringBuilder out = new StringBuilder();
        part.codePoints().forEach(c -> out.append(c == ' ' ? " " : Text.clean(Character.toString(c)).isEmpty() ? "·"
                : Character.toString(c)));
        return out.toString();
    }
}
