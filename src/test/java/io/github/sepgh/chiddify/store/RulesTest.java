package io.github.sepgh.chiddify.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.model.Rule;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RulesTest {
    @TempDir Path home;

    @Test
    void theKindCanBeLeftOut() {
        for (String[] pair : new String[][] {{"direct example.com", "direct suffix example.com"},
                {"block *.Ads.Example.", "block suffix ads.example"}, {"direct 192.0.2.0/24", "direct ip 192.0.2.0/24"},
                {"direct 2001:db8::1", "direct ip 2001:db8::1"}, {"proxy 6881-6889", "proxy port 6881-6889"},
                {"off block keyword ads", "off block keyword ads"}, {"direct process my program", "direct process my program"},
                {"direct bücher.example", "direct suffix xn--bcher-kva.example"}}) {
            assertEquals(pair[1], Rule.parse(pair[0]).toString());
            assertEquals(pair[1], Rule.parse(pair[1]).toString());
        }
        for (String bad : List.of("allow example.com", "direct", "direct firefox", "direct ip 1.2.3.4/33", "direct ip 1.2.3.400",
                "direct ip nope", "block port 70000", "block port 9-3", "direct domain a b", "direct country x", "direct ip", "direct 010.0.0.1", "direct ip 1.2.3.4/024", "direct 300.1.1.1", "direct 10.0.0",
                "direct process ssh # work", "direct process firefox           a program")) {
            assertThrows(IllegalArgumentException.class, () -> Rule.parse(bad), bad);
        }
    }

    @Test
    void matching() {
        assertTrue(Rule.parse("direct example.com").matches("www.Example.com", 443));
        assertFalse(Rule.parse("direct example.com").matches("notexample.com", 443));
        assertFalse(Rule.parse("direct domain example.com").matches("www.example.com", 443));
        assertTrue(Rule.parse("direct 192.0.2.0/25").matches("192.0.2.127", 443));
        assertFalse(Rule.parse("direct 192.0.2.0/25").matches("192.0.2.128", 443));
        assertFalse(Rule.parse("direct 192.0.2.0/25").matches("2001:db8::1", 443));
        assertTrue(Rule.parse("block 6881-6889").matches("any", 6889));
        assertFalse(Rule.parse("off block 80").matches("any", 80));
    }

    @Test
    void commentsMoveWithTheirRule() throws Exception {
        Path file = home.resolve("rules.conf");
        Files.writeString(file, "# work\ndirect example.com\n\n# ads\nblock keyword ads\n# end\n");
        Rules rules = Rules.read(file);
        rules.moved(1, 0).with(2, Rule.parse("proxy 80")).write(file);
        assertEquals("\n# ads\nblock keyword ads\n# work\ndirect suffix example.com\nproxy port 80\n# end\n",
                Files.readString(file));
        Files.writeString(file, "direct example.com\nnope\n");
        assertTrue(assertThrows(Failure.class, () -> Rules.read(file)).getMessage().contains("line 2"));
    }

    @Test
    void deletingKeepsTheComments() throws Exception {
        Path file = home.resolve("rules.conf");
        Files.writeString(file, "# about this file\n\n# mine\n#direct old.example\ndirect a.example\n# b\ndirect b.example\n");
        Rules.read(file).without(0).write(file);
        assertEquals("# about this file\n\n# mine\n#direct old.example\n# b\ndirect suffix b.example\n", Files.readString(file));
        Rules.read(file).without(0).write(file);
        assertEquals("# about this file\n\n# mine\n#direct old.example\n# b\n", Files.readString(file));
        Files.writeString(file, "# about this file\n\n");
        Rules.read(file).with(0, Rule.parse("block 25")).write(file);
        assertEquals("# about this file\n\nblock port 25\n", Files.readString(file));
    }

    @Test
    void aLinkedFileStaysLinked() throws Exception {
        Path real = Files.createDirectory(home.resolve("dotfiles")).resolve("mine.conf");
        Files.writeString(real, "port = 3000\n");
        var permissions = Files.getPosixFilePermissions(real.getParent());
        Path file = Files.createSymbolicLink(home.resolve("settings.conf"), real);
        Settings.write(file, "port", "4000");
        assertTrue(Files.isSymbolicLink(file));
        assertEquals("port = 4000\n", Files.readString(real));
        assertEquals(permissions, Files.getPosixFilePermissions(real.getParent()));
    }

    @Test
    void aSettingChangesOnlyItsLine() throws Exception {
        Path file = home.resolve("settings.conf");
        Files.writeString(file, "# mine\nport=3000\nallow_lan = no\n");
        Settings.write(file, "port", "4000");
        Settings.write(file, "bypass_lan", "no");
        assertEquals("# mine\nport = 4000\nallow_lan = no\nbypass_lan = no\n", Files.readString(file));
        assertFalse(Settings.read(file).bypassLan());
        assertThrows(Failure.class, () -> Settings.write(file, "port", "80"));
        for (var entry : Settings.DEFAULT.values().entrySet()) {
            Settings.write(file, entry.getKey(), entry.getValue());
        }
        assertEquals(Settings.DEFAULT, Settings.read(file));
    }
}
