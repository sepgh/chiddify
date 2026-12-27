package io.github.sepgh.chiddify.ui;

import dev.tamboui.style.Color;
import dev.tamboui.style.Style;

/**
 * Styles made of the terminal's own 16 colours, so the interface follows the desktop's theme. The background is never
 * painted, and nothing is shown by colour alone.
 */
record Look(Style plain, Style strong, Style secondary, Style border, Style accent, Style good, Style bad, Style warning,
        Style selected) {

    static Look of(boolean colour) {
        Style plain = Style.EMPTY;
        if (!colour) {
            return new Look(plain, plain.bold(), plain, plain, plain.bold(), plain, plain.bold(), plain, plain.reversed());
        }
        return new Look(plain, plain.bold(), plain.fg(Color.indexed(7)), plain.fg(Color.indexed(8)),
                plain.fg(Color.indexed(4)), plain.fg(Color.indexed(2)), plain.fg(Color.indexed(1)),
                plain.fg(Color.indexed(3)), plain.bg(Color.indexed(0)).bold());
    }
}
