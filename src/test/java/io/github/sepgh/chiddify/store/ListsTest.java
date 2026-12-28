package io.github.sepgh.chiddify.store;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.sepgh.chiddify.model.Rule;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ListsTest {
    @TempDir Path work;

    static List<Rule> rules(String... lines) {
        return List.of(lines).stream().map(Rule::parse).toList();
    }

    @Test
    void addresses() {
        assertEquals(Set.of("geosite-category-ads-all", "geoip-de", "geosite-malware", "geoip-malware"),
                Lists.needed(rules("block ads", "direct country DE", "block list malware", "off block list phishing")));
        assertEquals("https://raw.githubusercontent.com/SagerNet/sing-geoip/rule-set/geoip-de.srs", Lists.address("geoip-de").toString());
        assertEquals("https://raw.githubusercontent.com/hiddify/hiddify-geo/rule-set/block/geoip-malware.srs",
                Lists.address("geoip-malware").toString());
        assertEquals("https://raw.githubusercontent.com/hiddify/hiddify-geo/rule-set/country/geosite-ru.srs",
                Lists.address("geosite-ru").toString());
        // Upstream has a file for this one, with the sites of another country.
        assertEquals(Set.of("geoip-br"), Lists.needed(rules("direct country br")));
        assertEquals(Set.of(), Lists.needed(rules("direct country sh")));
        assertEquals(List.of(".uk", ".gb"), Rule.parse("direct country uk").endings());
        for (String wrong : List.of("block list nonsense", "direct country xx", "direct country germany", "direct country ../a")) {
            assertThrows(IllegalArgumentException.class, () -> Rule.parse(wrong), wrong);
        }
    }

    @Test
    void anEmptyListWaitsForTheRealOne() throws Exception {
        Lists lists = new Lists(work);
        List<Rule> rules = rules("block ads");
        String name = "geosite-category-ads-all";
        lists.prepare(rules);
        byte[] empty = Files.readAllBytes(lists.file(name));
        Lists.check(empty);
        assertEquals(List.of(name), lists.due(rules, false));
        for (byte[] broken : List.of(new byte[0], "404: Not Found".getBytes(), java.util.Arrays.copyOf(empty, empty.length - 3),
                new byte[] {'S', 'R', 'S', 9, 0, 0, 0})) {
            assertThrows(IOException.class, () -> lists.download(name, address -> broken));
            assertArrayEquals(empty, Files.readAllBytes(lists.file(name)));
        }
        java.io.ByteArrayOutputStream real = new java.io.ByteArrayOutputStream();
        real.write(new byte[] {'S', 'R', 'S', 1});
        byte[] random = new byte[500];
        new java.util.Random(1).nextBytes(random);
        try (var deflater = new java.util.zip.DeflaterOutputStream(real)) {
            deflater.write(random);
        }
        lists.download(name, address -> real.toByteArray());
        lists.prepare(rules);
        assertEquals(List.of(), lists.due(rules, true));
        lists.file(name).toFile().setLastModified(System.currentTimeMillis() - 8 * 24 * 3_600_000L);
        assertEquals(List.of(), lists.due(rules, false));
        assertEquals(List.of(name), lists.due(rules, true));
        lists.sweep(List.of());
        assertFalse(Files.exists(lists.file(name)));
    }
}
