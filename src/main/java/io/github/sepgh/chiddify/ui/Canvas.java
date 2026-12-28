package io.github.sepgh.chiddify.ui;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;
import dev.tamboui.text.CharWidth;
import io.github.sepgh.chiddify.Text;
import java.util.ArrayList;
import java.util.List;

/** One picture of the interface, and what a click on each part of it does. */
final class Canvas {
    private record Zone(Rect area, Runnable click) {}

    private final Buffer buffer;
    private final Look look;
    private final List<Zone> zones = new ArrayList<>();

    Canvas(Buffer buffer, Look look) {
        this.buffer = buffer;
        this.look = look;
    }

    Look look() {
        return look;
    }

    /** Writes text that is cut when it needs more than {@code width} columns. Returns the column after it. */
    int text(int x, int y, int width, String text, Style style) {
        if (width <= 0 || y < 0 || y >= buffer.height()) {
            return x;
        }
        String cut = look.icons(cut(Text.visible(text), width));
        buffer.setString(x, y, cut, style);
        return x + CharWidth.of(cut);
    }

    /** Writes text that ends before column {@code end}. Returns the column where it starts. */
    int right(int end, int y, int width, String text, Style style) {
        String cut = look.icons(cut(Text.visible(text), width));
        int x = end - CharWidth.of(cut);
        buffer.setString(x, y, cut, style);
        return x;
    }

    /** Writes text as it is, with no other icons. */
    void exact(int x, int y, String text, Style style) {
        buffer.setString(x, y, text, style);
    }

    static String cut(String text, int width) {
        if (CharWidth.of(text) <= width) {
            return text;
        }
        return width < 1 ? "" : CharWidth.substringByWidth(text, width - 1) + "…";
    }

    /** Gives a row or an area a style, and keeps its text. */
    void style(Rect area, Style style) {
        buffer.setStyle(area, style);
    }

    void line(int x, int y, int width) {
        text(x, y, width, "─".repeat(Math.max(width, 0)), look.border());
    }

    /** An empty box with rounded corners. Clicks below it no longer count. */
    void box(Rect area, String title) {
        buffer.clear(area);
        zones.add(new Zone(area, () -> { }));
        text(area.x(), area.y(), area.width(), "╭" + "─".repeat(area.width() - 2) + "╮", look.border());
        for (int y = area.y() + 1; y < area.bottom() - 1; y++) {
            text(area.x(), y, 1, "│", look.border());
            text(area.right() - 1, y, 1, "│", look.border());
        }
        text(area.x(), area.bottom() - 1, area.width(), "╰" + "─".repeat(area.width() - 2) + "╯", look.border());
        if (!title.isEmpty()) {
            text(area.x() + 2, area.y(), area.width() - 4, " " + title + " ", look.accent().bold());
        }
    }

    void onClick(Rect area, Runnable click) {
        zones.add(new Zone(area, click));
    }

    /** What was drawn last is on top. */
    boolean click(int x, int y) {
        for (Zone zone : zones.reversed()) {
            if (zone.area().contains(x, y)) {
                zone.click().run();
                return true;
            }
        }
        return false;
    }
}
