package io.github.sepgh.chiddify.importer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.Text;
import io.github.sepgh.chiddify.importer.Input.Subscription;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class InputReaderTest {
    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        "https://a.test/s?t=1, https://a.test/s?t=1, -",
        "https://a.test/s#My%20sub, https://a.test/s, My sub",
        "hiddify://import/https://a.test/s?t=1&u=2#Home, https://a.test/s?t=1&u=2, Home",
        "hiddify://import/https%3A%2F%2Fa.test%2Fs, https://a.test/s, -",
        "hiddify://install-config?url=https%3A%2F%2Fa.test%2Fs%3Fa%3Db#Name, https://a.test/s?a=b, Name",
        "hiddify://install-config/?url=https://a.test/s, https://a.test/s, -",
        "clash://install-config?url=https%3A%2F%2Fa.test%2Fs&name=N%20x, https://a.test/s, N x",
        "sing-box://import-remote-profile?url=https%3A%2F%2Fa.test%2Fs#SB, https://a.test/s, SB",
        "v2rayng://install-sub?url=https%3A%2F%2Fa.test%2Fs%23R, https://a.test/s, R",
        "clashmeta://install-config?url=https%3A%2F%2Fa.test%2Fs, https://a.test/s, -",
        "sub://aHR0cHM6Ly9hLnRlc3Qvcw==#S, https://a.test/s, S",
    })
    void subscriptionAddresses(String text, String url, String name) {
        assertEquals(new Subscription(url, name), InputReader.read(" " + text + "\n"));
    }

    @Test
    void appLinkAroundAServer() {
        Input.Entries entries = (Input.Entries) InputReader.read("hiddify://import/vless://id@h:443?type=ws#One");
        assertEquals("vless://id@h:443?type=ws#One", entries.entries().getFirst().content());
        assertEquals("One", entries.entries().getFirst().name());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  \n ", "hello", "hiddify://import/", "{\"a\":1}", "{bad", "[1]", "henc://abcd", "aGVsbG8gd29ybGQ="})
    void refusesWhatItDoesNotKnow(String text) {
        assertThrows(Failure.class, () -> InputReader.read(text));
    }

    @Test
    void refusesEndlessWrapping() {
        assertThrows(Failure.class, () -> InputReader.read("hiddify://import/".repeat(20) + "https://a.test"));
    }

    @Test
    void namesCannotTouchTheTerminal() {
        String name = Text.name("a\u001b]0;x\u0007b\u009b31m\n\u202ec\u2066 🇩🇪 " + "x".repeat(500));
        assertFalse(name.chars().anyMatch(Character::isISOControl));
        assertFalse(name.contains("\u202e"));
        assertEquals(120, name.codePointCount(0, name.length()));
    }
}
