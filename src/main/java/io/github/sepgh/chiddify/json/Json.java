package io.github.sepgh.chiddify.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** JSON as plain collections: Map, List, String, Long, Double, Boolean and null. */
public final class Json {
    private static final int MAX_DEPTH = 200;

    private final String text;
    private int at;
    private int depth;

    private Json(String text) {
        this.text = text;
    }

    public static Object parse(String text) {
        Json parser = new Json(text);
        parser.skipSpace();
        Object value = parser.value();
        parser.skipSpace();
        if (parser.at < text.length()) {
            throw parser.error("unexpected text after the end");
        }
        return value;
    }

    /** Parses text that must be an object. */
    public static Map<String, Object> parseObject(String text) {
        Map<String, Object> map = asMap(parse(text));
        if (map == null) {
            throw new JsonException("expected a JSON object");
        }
        return map;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> asList(Object value) {
        return value instanceof List<?> list ? (List<Object>) list : null;
    }

    /** The objects in a list field; an absent or odd field is empty. */
    public static List<Map<String, Object>> maps(Map<String, Object> from, String key) {
        List<Map<String, Object>> found = new ArrayList<>();
        List<Object> list = asList(from.get(key));
        if (list != null) {
            for (Object item : list) {
                Map<String, Object> map = asMap(item);
                if (map != null) {
                    found.add(map);
                }
            }
        }
        return found;
    }

    public static String string(Map<String, Object> from, String key, String otherwise) {
        return from.get(key) instanceof String s ? s : otherwise;
    }

    public static long number(Map<String, Object> from, String key, long otherwise) {
        return from.get(key) instanceof Number n ? n.longValue() : otherwise;
    }

    public static boolean bool(Map<String, Object> from, String key, boolean otherwise) {
        return from.get(key) instanceof Boolean b ? b : otherwise;
    }

    /** A map that keeps its order, from keys and values in turn. */
    public static Map<String, Object> object(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    public static Object copy(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((k, v) -> copy.put((String) k, copy(v)));
            return copy;
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            list.forEach(v -> copy.add(copy(v)));
            return copy;
        }
        return value;
    }

    public static String write(Object value) {
        StringBuilder out = new StringBuilder();
        write(out, value, -1);
        return out.toString();
    }

    public static String pretty(Object value) {
        StringBuilder out = new StringBuilder();
        write(out, value, 0);
        return out.append('\n').toString();
    }

    private static void write(StringBuilder out, Object value, int indent) {
        switch (value) {
            case null -> out.append("null");
            case String s -> quote(out, s);
            case Double d when d.isNaN() || d.isInfinite() -> out.append("null");
            case Number n -> out.append(n);
            case Boolean b -> out.append(b);
            case Map<?, ?> map -> {
                out.append('{');
                boolean first = true;
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    first = separate(out, first, indent);
                    quote(out, (String) entry.getKey());
                    out.append(indent < 0 ? ":" : ": ");
                    write(out, entry.getValue(), indent < 0 ? -1 : indent + 1);
                }
                close(out, first, indent, '}');
            }
            case List<?> list -> {
                out.append('[');
                boolean first = true;
                for (Object item : list) {
                    first = separate(out, first, indent);
                    write(out, item, indent < 0 ? -1 : indent + 1);
                }
                close(out, first, indent, ']');
            }
            default -> throw new JsonException("cannot write " + value.getClass().getName());
        }
    }

    private static boolean separate(StringBuilder out, boolean first, int indent) {
        if (!first) {
            out.append(',');
        }
        if (indent >= 0) {
            out.append('\n').append("  ".repeat(indent + 1));
        }
        return false;
    }

    private static void close(StringBuilder out, boolean empty, int indent, char bracket) {
        if (!empty && indent >= 0) {
            out.append('\n').append("  ".repeat(indent));
        }
        out.append(bracket);
    }

    private static void quote(StringBuilder out, String s) {
        out.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20 || c == 0x7f || (c >= 0x80 && c < 0xa0) || c == 0x2028 || c == 0x2029) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }

    private Object value() {
        if (at >= text.length()) {
            throw error("unexpected end");
        }
        return switch (text.charAt(at)) {
            case '{' -> object();
            case '[' -> array();
            case '"' -> string();
            case 't' -> word("true", Boolean.TRUE);
            case 'f' -> word("false", Boolean.FALSE);
            case 'n' -> word("null", null);
            default -> number();
        };
    }

    private Map<String, Object> object() {
        enter();
        Map<String, Object> map = new LinkedHashMap<>();
        if (!next('}')) {
            do {
                skipSpace();
                if (at >= text.length() || text.charAt(at) != '"') {
                    throw error("expected a name");
                }
                String key = string();
                if (!next(':')) {
                    throw error("expected ':'");
                }
                skipSpace();
                map.put(key, value());
            } while (next(','));
            if (!next('}')) {
                throw error("expected ',' or '}'");
            }
        }
        depth--;
        return map;
    }

    private List<Object> array() {
        enter();
        List<Object> list = new ArrayList<>();
        if (!next(']')) {
            do {
                skipSpace();
                list.add(value());
            } while (next(','));
            if (!next(']')) {
                throw error("expected ',' or ']'");
            }
        }
        depth--;
        return list;
    }

    private void enter() {
        at++;
        if (++depth > MAX_DEPTH) {
            throw error("nested too deeply");
        }
    }

    private boolean next(char wanted) {
        skipSpace();
        if (at < text.length() && text.charAt(at) == wanted) {
            at++;
            return true;
        }
        return false;
    }

    private String string() {
        StringBuilder out = new StringBuilder();
        at++;
        while (at < text.length()) {
            char c = text.charAt(at++);
            if (c == '"') {
                return out.toString();
            }
            if (c == '\\') {
                out.append(escape());
            } else if (c < 0x20) {
                throw error("control character in a string");
            } else {
                out.append(c);
            }
        }
        throw error("string without an end");
    }

    private char escape() {
        if (at >= text.length()) {
            throw error("string without an end");
        }
        char c = text.charAt(at++);
        return switch (c) {
            case '"', '\\', '/' -> c;
            case 'b' -> '\b';
            case 'f' -> '\f';
            case 'n' -> '\n';
            case 'r' -> '\r';
            case 't' -> '\t';
            case 'u' -> {
                if (at + 4 > text.length()) {
                    throw error("bad \\u escape");
                }
                int code = 0;
                for (int i = 0; i < 4; i++) {
                    int digit = Character.digit(text.charAt(at++), 16);
                    if (digit < 0) {
                        throw error("bad \\u escape");
                    }
                    code = code * 16 + digit;
                }
                yield (char) code;
            }
            default -> throw error("bad escape");
        };
    }

    private Object word(String word, Object value) {
        if (!text.startsWith(word, at)) {
            throw error("unexpected text");
        }
        at += word.length();
        return value;
    }

    private Object number() {
        int start = at;
        while (at < text.length() && "+-.eE0123456789".indexOf(text.charAt(at)) >= 0) {
            at++;
        }
        String s = text.substring(start, at);
        if (!s.matches("-?(0|[1-9]\\d*)(\\.\\d+)?([eE][+-]?\\d+)?")) {
            at = start;
            throw error("unexpected text");
        }
        if (s.matches("-?\\d{1,18}")) {
            return Long.valueOf(s);
        }
        return Double.valueOf(s);
    }

    private void skipSpace() {
        while (at < text.length() && " \t\r\n".indexOf(text.charAt(at)) >= 0) {
            at++;
        }
    }

    private JsonException error(String what) {
        int line = 1;
        int column = 1;
        for (int i = 0; i < Math.min(at, text.length()); i++) {
            if (text.charAt(i) == '\n') {
                line++;
                column = 1;
            } else {
                column++;
            }
        }
        return new JsonException("invalid JSON at line " + line + ", column " + column + ": " + what);
    }
}
