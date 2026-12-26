package io.github.sepgh.chiddify.importer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.sepgh.chiddify.RealCore;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.model.Server;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ImporterTest {
    static final String ID = "11111111-2222-3333-4444-555555555555";
    static final String KEY = "0cYXVPc7Lv3nZ9ub1cAGHs9jtVnTnq1cKW8sQ0ho3nM";

    @TempDir Path work;
    Importer importer;

    @BeforeEach
    void setUp() {
        importer = new Importer(new CoreParser(RealCore.path(), work));
    }

    @AfterEach
    void leavesNoFiles() throws Exception {
        try (var files = Files.list(work)) {
            assertEquals(List.of(), files.map(Path::getFileName).map(Path::toString).filter(f -> f.startsWith(".new")).toList());
        }
    }

    ImportResult read(String text) {
        return importer.read((Input.Entries) InputReader.read(text), "p1", true);
    }

    static String b64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes());
    }

    static List<String> names(ImportResult result) {
        return result.servers().stream().map(Server::name).toList();
    }

    static String vless(String query, String name) {
        return "vless://" + ID + "@192.0.2.1:443?" + query + "#" + name;
    }

    @Test
    void everyLinkKind() {
        List<String> links = List.of(
                vless("security=reality&pbk=" + KEY + "&sid=ab12&sni=a.test&fp=chrome&flow=xtls-rprx-vision&type=tcp", "reality"),
                vless("security=tls&sni=a.test&type=ws&path=%2Fa", "ws"),
                vless("security=tls&sni=a.test&type=grpc&serviceName=g", "grpc"),
                vless("security=tls&sni=a.test&type=xhttp&path=%2Fx&mode=auto", "xhttp"),
                vless("security=tls&sni=a.test&type=httpupgrade&path=%2Fh", "upgrade"),
                vless("security=none&type=kcp", "kcp"),
                "vmess://" + b64("{\"v\":\"2\",\"ps\":\"vm 🇩🇪\",\"add\":\"192.0.2.2\",\"port\":\"443\",\"id\":\"" + ID
                        + "\",\"aid\":\"0\",\"net\":\"ws\",\"path\":\"/\",\"tls\":\"tls\"}"),
                "trojan://pw@192.0.2.3:443?sni=a.test#trojan",
                "ss://" + b64("aes-256-gcm:pw") + "@192.0.2.4:8388#ss",
                "hysteria2://pw@192.0.2.5:443?sni=a.test#hysteria2", "hy2://pw@192.0.2.6:443?sni=a.test#hy2",
                "tuic://" + ID + ":pw@192.0.2.7:443?sni=a.test&congestion_control=bbr#tuic",
                "anytls://pw@192.0.2.8:443?sni=a.test#anytls", "socks://u:p@192.0.2.9:1080#socks");
        ImportResult plain = read(String.join("\n", links));
        assertEquals(List.of(), plain.rejected());
        assertEquals(List.of("reality", "ws", "grpc", "xhttp", "upgrade", "kcp", "vm 🇩🇪", "trojan", "ss", "hysteria2",
                "hy2", "tuic", "anytls", "socks"), names(plain));
        assertEquals(plain, read(b64(String.join("\r\n", links))));
        assertEquals("reality tcp", plain.servers().getFirst().transport());
        assertEquals("tls ws", plain.servers().get(1).transport());
        assertEquals("192.0.2.2", plain.servers().get(6).host());
        assertEquals(443, plain.servers().get(6).port());
    }

    @Test
    void oneBrokenLinkAmongMany() {
        List<String> links = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            links.add(vless("security=none&type=ws&path=%2F" + i, "n" + i));
        }
        links.add(17, "ss://" + b64("nope-cipher:secretpassword") + "@192.0.2.2:8388#broken");
        links.add(30, "foo://secretpassword@x#what");
        links.add("vless://bad#nouser");
        links.add("https://a.test/secretpassword");
        links.add("just text");
        ImportResult result = read("# comment\n" + String.join("\n", links));
        assertEquals(40, result.usable());
        assertEquals("n0", names(result).getFirst());
        assertEquals("n39", names(result).getLast());
        List<String> rejected = result.rejected().stream().map(r -> r.entry() + " | " + r.reason()).toList();
        assertEquals(5, rejected.size(), rejected.toString());
        assertEquals("line 19: ss \"broken\" | unknown method: nope-cipher", rejected.get(0));
        assertEquals("line 32: foo \"what\" | not understood by the core", rejected.get(1));
        assertEquals("line 44: vless \"nouser\" | the user ID is missing", rejected.get(2));
        assertTrue(rejected.get(3).contains("web address"), rejected.get(3));
        assertEquals("line 46: not a link | not understood by the core", rejected.get(4));
        assertFalse(rejected.toString().contains("secretpassword"));
    }

    @Test
    void nothingButBrokenLinks() {
        ImportResult result = read("ss://" + b64("nope-cipher:pw") + "@192.0.2.2:8388#a\nss://" + b64("nope-cipher:pw")
                + "@192.0.2.3:8388#b");
        assertEquals(0, result.usable());
        assertEquals(List.of("unknown method: nope-cipher", "unknown method: nope-cipher"),
                result.rejected().stream().map(r -> r.reason()).toList());
    }

    @Test
    void nearTwinsAreKeptAndCopiesAreNot() {
        ImportResult result = read(String.join("\n", vless("security=tls&sni=a.test&type=ws&path=%2Fa", "same"),
                vless("security=tls&sni=b.test&type=ws&path=%2Fa", "same"),
                vless("security=tls&sni=a.test&type=ws&path=%2Fb", "same"),
                vless("security=tls&sni=a.test&type=ws&path=%2Fa", "copy")));
        assertEquals(3, result.usable());
        assertEquals(3, result.servers().stream().map(Server::id).distinct().count());
    }

    @Test
    void idsAreStablePerProfile() {
        Input.Entries input = (Input.Entries) InputReader.read(vless("type=ws", "a"));
        String first = importer.read(input, "p1", true).servers().getFirst().id();
        assertEquals(first, importer.read(input, "p1", true).servers().getFirst().id());
        assertNotEquals(first, importer.read(input, "p2", true).servers().getFirst().id());
    }

    @Test
    void messagesFromProviders() {
        ImportResult result = read(String.join("\n", "vless://" + ID + "@0.0.0.0:1?type=tcp#Expires%20soon",
                "trojan://x@127.0.0.1:443#Buy%20more", vless("type=ws", "real")));
        assertEquals(List.of("real"), names(result));
        assertTrue(result.rejected().stream().allMatch(r -> r.reason().startsWith("a message from the provider")));
    }

    @Test
    void clash() {
        ImportResult result = read("""
                port: 7890
                proxies:
                  - {name: "one, two", type: vless, server: 192.0.2.1, port: 443, uuid: %s, tls: true, network: ws, ws-opts: {path: /a}}
                  # a comment
                  - name: 'block'
                    type: trojan
                    server: 192.0.2.2
                    port: 443
                    password: pw
                  - name: broken
                    type: ss
                    server: 192.0.2.3
                    port: 1000
                    cipher: nope
                    password: pw
                  - { name: "\\U0001F1E9\\U0001F1EA de", type: hysteria2, server: 192.0.2.4, port: 443, password: pw }
                proxy-groups:
                  - {name: G, type: select, proxies: [block]}
                rules:
                  - MATCH,G
                """.formatted(ID));
        assertEquals(List.of("one, two", "block", "🇩🇪 de"), names(result));
        assertEquals(1, result.rejected().size());
        assertEquals("proxy \"broken\"", result.rejected().getFirst().entry());
    }

    @Test
    void singBoxWithADetour() {
        ImportResult result = read("""
                {"outbounds":[{"type":"selector","tag":"sel","outbounds":["a"]},{"type":"direct","tag":"d"},
                {"type":"vless","tag":"a","server":"192.0.2.1","server_port":443,"uuid":"%s","detour":"b"},
                {"type":"trojan","tag":"b","server":"192.0.2.2","server_port":443,"password":"p"},
                {"type":"shadowsocks","tag":"bad","server":"192.0.2.2","server_port":443,"password":"p","method":"zz"}]}
                """.formatted(ID));
        assertEquals(List.of("a", "b"), names(result));
        assertEquals(result.servers().get(1).id(), result.servers().get(0).detour());
        assertEquals("shadowsocks \"bad\"", result.rejected().getFirst().entry());
    }

    @Test
    void xray() {
        String one = """
                {"remarks":"%s","outbounds":[{"tag":"proxy","protocol":"vless","settings":{"vnext":[{"address":"192.0.2.1",
                "port":%d,"users":[{"id":"%s","encryption":"none"}]}]},"streamSettings":{"network":"xhttp","security":"tls",
                "tlsSettings":{"serverName":"a.test"},"xhttpSettings":{"path":"/x"}}},{"tag":"direct","protocol":"freedom"}]}""";
        ImportResult many = read("[" + one.formatted("One", 443, ID) + "," + one.formatted("Two", 444, ID) + "]");
        assertEquals(List.of("One", "Two"), names(many));
        assertEquals(List.of(), many.rejected());
        assertEquals("tls xhttp", many.servers().getFirst().transport());
        assertEquals(List.of("One"), names(read(one.formatted("One", 443, ID))));
    }

    @Test
    void sip008() {
        ImportResult result = read("""
                {"version":1,"servers":[{"id":"x","remarks":"sip","server":"192.0.2.4","server_port":8388,
                "password":"p","method":"aes-256-gcm"},{"remarks":"v6","server":"2001:db8::1","server_port":8388,
                "password":"p","method":"aes-256-gcm"}]}""");
        assertEquals(List.of("sip", "v6"), names(result));
        assertEquals("p", Json.string(result.servers().getFirst().outbound(), "password", ""));
        assertEquals("2001:db8::1", result.servers().get(1).host());
    }

    @Test
    void wireGuard() {
        ImportResult result = read("""
                [Interface]
                PrivateKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=
                Address = 10.0.0.2/32
                [Peer]
                PublicKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAE=
                AllowedIPs = 0.0.0.0/0
                Endpoint = 192.0.2.5:51820
                """);
        assertEquals(1, result.usable());
        assertTrue(result.servers().getFirst().endpoint());
        assertEquals("192.0.2.5", result.servers().getFirst().host());
    }

    @Test
    void aChainWithoutItsLastServerIsLeftOut() {
        ImportResult result = read("""
                {"outbounds":[
                {"type":"socks","tag":"a","server":"192.0.2.1","server_port":1080,"detour":"b"},
                {"type":"socks","tag":"b","server":"192.0.2.2","server_port":1080,"detour":"c"},
                {"type":"shadowsocks","tag":"c","server":"192.0.2.3","server_port":8388,"method":"nope","password":"p"},
                {"type":"socks","tag":"d","server":"192.0.2.4","server_port":1080}]}""");
        assertEquals(List.of("d"), names(result));
        assertEquals(3, result.rejected().size());
    }

    @Test
    void largeListsAreQuick() {
        StringBuilder links = new StringBuilder();
        for (int i = 0; i < 5000; i++) {
            links.append(vless("security=tls&sni=a.test&type=ws&path=%2F" + i, "Server%20" + i)).append('\n');
        }
        ImportResult result = assertTimeout(java.time.Duration.ofSeconds(10), () -> read(links.toString()));
        assertEquals(5000, result.usable());
    }
}
