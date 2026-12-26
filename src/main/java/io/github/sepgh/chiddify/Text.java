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
        return out.toString().strip().replaceAll(" {2,}", " ");
    }

    /** A name for display and storage, never too long. */
    public static String name(String s) {
        String clean = clean(s);
        if (clean.codePointCount(0, clean.length()) <= LONGEST_NAME) {
            return clean;
        }
        return clean.substring(0, clean.offsetByCodePoints(0, LONGEST_NAME)).strip();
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
