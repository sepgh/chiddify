package io.github.sepgh.chiddify;

import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;

/** Text that comes from outside: names, base64 and percent encoding. */
public final class Text {
    private static final int LONGEST_NAME = 120;

    private Text() {}

    /** One line without anything that could act on a terminal or reorder the text around it. */
    public static String clean(String s) {
        return visible(s).strip().replaceAll(" {2,}", " ");
    }

    /** The same with every space kept, for text that is drawn at a place. */
    public static String visible(String s) {
        StringBuilder out = new StringBuilder();
        s.codePoints().forEach(c -> {
            boolean direction = (c >= 0x202a && c <= 0x202e) || (c >= 0x2066 && c <= 0x2069)
                    || c == 0x200e || c == 0x200f || c == 0x061c;
            if (Character.isISOControl(c) || Character.isWhitespace(c) || c == 0x2028 || c == 0x2029) {
                out.append(' ');
            } else if (!direction && Character.getType(c) != Character.SURROGATE) {
                out.appendCodePoint(c);
            }
        });
        return out.toString();
    }

    /** A name for display and storage, never too long. */
    public static String name(String s) {
        String clean = clean(s);
        if (clean.codePointCount(0, clean.length()) <= LONGEST_NAME) {
            return clean;
        }
        return clean.substring(0, clean.offsetByCodePoints(0, LONGEST_NAME)).strip();
    }

    /** How many columns the text takes in a terminal, for clean text. */
    public static int width(String s) {
        int width = 0;
        int previous = 0;
        boolean halfFlag = false;
        for (int c : s.codePoints().toArray()) {
            int type = Character.getType(c);
            if (type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK || type == Character.FORMAT
                    || previous == 0x200d || (c >= 0x1f3fb && c <= 0x1f3ff)) {
                previous = c;
                continue;
            }
            boolean flag = c >= 0x1f1e6 && c <= 0x1f1ff;
            if (flag && halfFlag) {
                halfFlag = false;
            } else {
                halfFlag = flag;
                width += flag || wide(c) ? 2 : 1;
            }
            previous = c;
        }
        return width;
    }

    private static boolean wide(int c) {
        return (c >= 0x1100 && c <= 0x115f) || (c >= 0x2e80 && c <= 0xa4cf && c != 0x303f) || (c >= 0xac00 && c <= 0xd7a3)
                || (c >= 0xf900 && c <= 0xfaff) || (c >= 0xfe30 && c <= 0xfe6f) || (c >= 0xff00 && c <= 0xff60)
                || (c >= 0xffe0 && c <= 0xffe6) || Character.isEmojiPresentation(c) || (c >= 0x20000 && c <= 0x3fffd);
    }

    /** The text cut or filled to exactly this many columns. */
    public static String fit(String s, int columns) {
        int width = width(s);
        if (width <= columns) {
            return s + " ".repeat(columns - width);
        }
        String cut = s;
        while (width(cut) > columns - 1) {
            cut = cut.substring(0, cut.offsetByCodePoints(cut.length(), -1));
        }
        return cut + "…" + " ".repeat(columns - 1 - width(cut));
    }

    /** Percent decoding that leaves a plus sign alone and returns broken text unchanged. */
    public static String percentDecode(String s) {
        try {
            return URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return s;
        }
    }

    /** Decodes standard or URL-safe base64, with or without padding and line breaks, that holds UTF-8 text. */
    public static Optional<String> base64(String s) {
        String compact = s.replaceAll("\\s", "").replace('-', '+').replace('_', '/').replaceAll("=+$", "");
        if (compact.isEmpty() || !compact.matches("[A-Za-z0-9+/]+")) {
            return Optional.empty();
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(compact);
            return Optional.of(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
        } catch (IllegalArgumentException | CharacterCodingException e) {
            return Optional.empty();
        }
    }
}
