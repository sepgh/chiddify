package io.github.sepgh.chiddify.ui;

import dev.tamboui.style.Color;
import dev.tamboui.style.Style;

/**
 * Styles made of the terminal's own 16 colours, so the interface follows the desktop's theme. The background is never
 * painted, and nothing is shown by colour alone.
 */
record Look(Style plain, Style strong, Style secondary, Style border, Style accent, Style good, Style bad, Style warning,
        Style selected, boolean plainIcons) {
    private static final String ICONS = "●○◌…↓↑·›✕▌─│├┤╭╮╰╯▁▂▃▄▅▆▇█▓░▀↯★";
    private static final String LETTERS = "*o~.v^->x>-|++++++_.-=+*%##.\"!*";

    static Look of(boolean colour) {
        Style plain = Style.EMPTY;
        if (!colour) {
            return new Look(plain, plain.bold(), plain, plain, plain.bold(), plain, plain.bold(), plain, plain.reversed(), false);
        }
        return new Look(plain, plain.bold(), plain.fg(Color.indexed(7)), plain.fg(Color.indexed(8)),
                plain.fg(Color.indexed(4)), plain.fg(Color.indexed(2)), plain.fg(Color.indexed(1)),
                plain.fg(Color.indexed(3)), plain.bg(Color.indexed(0)).bold(), false);
    }

    Look withPlainIcons(boolean value) {
        return new Look(plain, strong, secondary, border, accent, good, bad, warning, selected, value);
    }

    /** The text with icons that every font has, when the user wants that. */
    String icons(String text) {
        if (!plainIcons) {
            return text;
        }
        StringBuilder result = new StringBuilder(text);
        for (int i = 0; i < result.length(); i++) {
            int icon = ICONS.indexOf(result.charAt(i));
            if (icon >= 0) {
                result.setCharAt(i, LETTERS.charAt(icon));
            }
        }
        return result.toString();
    }
}
