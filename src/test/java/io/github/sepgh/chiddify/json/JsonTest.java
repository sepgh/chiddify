package io.github.sepgh.chiddify.json;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JsonTest {
    @Test
    void roundTrip() {
        Object value = Json.object("text", "a\"b\\c\n\u001b[31m é 🚀", "n", 443L, "d", 1.5, "yes", true, "none", null,
                "list", List.of(1L, List.of(), Json.object()));
        assertEquals(value, Json.parse(Json.write(value)));
        assertEquals(value, Json.parse(Json.pretty(value)));
    }

    @Test
    void neverWritesRawControlCharacters() {
        assertFalse(Json.write("\u001b\u009b\u007f").chars().anyMatch(Character::isISOControl));
    }

    @Test
    void readsEscapes() {
        assertEquals("é/🚀", Json.parse(" \"\\u00e9\\/\\ud83d\\ude80\" "));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{", "[1,]", "{\"a\" 1}", "{\"a\":1}x", "\"abc", "01", "1.", "nul", "\"\\x\"", "\"\\u12\"", "-"})
    void refusesBadText(String text) {
        assertThrows(JsonException.class, () -> Json.parse(text));
    }

    @Test
    void refusesDeepNesting() {
        assertThrows(JsonException.class, () -> Json.parse("[".repeat(100_000)));
    }

    @Test
    void saysWhere() {
        assertEquals("invalid JSON at line 2, column 5: unexpected text",
                assertThrows(JsonException.class, () -> Json.parse("{\n\"a\":x}")).getMessage());
    }
}
