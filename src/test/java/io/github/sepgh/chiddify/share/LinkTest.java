package io.github.sepgh.chiddify.share;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.sepgh.chiddify.RealCore;
import io.github.sepgh.chiddify.importer.CoreParser;
import io.github.sepgh.chiddify.importer.Importer;
import io.github.sepgh.chiddify.importer.Input;
import io.github.sepgh.chiddify.importer.InputReader;
import io.github.sepgh.chiddify.model.Server;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Every link goes through the real core and back. */
class LinkTest {
    static final String ID = "11111111-1111-1111-1111-111111111111";
    static final String KEY = "jNXHt1yRo0vDuchQlIP6Z0ZvjT3KtzVI-T4E7RoLJS0";

    @TempDir Path work;

    List<Server> read(String text) {
        return new Importer(new CoreParser(RealCore.path(), work)).read((Input.Entries) InputReader.read(text), "p", false).servers();
    }

    @Test
    void theSameServerComesBack() {
        String vmess = "vmess://" + Base64.getEncoder().encodeToString(("{\"v\":\"2\",\"ps\":\"vm\",\"add\":\"example.com\","
                + "\"port\":\"443\",\"id\":\"" + ID + "\",\"aid\":\"0\",\"scy\":\"auto\",\"net\":\"grpc\",\"path\":\"svc\","
                + "\"type\":\"gun\",\"tls\":\"tls\",\"sni\":\"a.example\",\"fp\":\"chrome\"}").getBytes());
        String start = "vless://" + ID + "@example.com:443?encryption=none&";
        List<String> links = List.of(
                start + "security=reality&pbk=" + KEY + "&sid=ab12&sni=a.example&fp=chrome&flow=xtls-rprx-vision&type=tcp#1%20%F0%9F%87%A9",
                start + "security=reality&pbk=" + KEY + "&sid=ab12&sni=a.example&fp=chrome&type=xhttp&path=%2Fx&mode=auto#2",
                start + "security=tls&sni=a.example&fp=firefox&type=ws&path=%2Fp%3Fed%3D2048&host=h.example#3",
                start + "security=tls&sni=a.example&alpn=h2&type=grpc&serviceName=svc&allowInsecure=1#4",
                start + "security=tls&sni=a.example&type=httpupgrade&path=%2Fu&host=h.example#5",
                start + "security=none&type=tcp&headerType=http&host=h.example&path=%2F#6",
                "vless://" + ID + "@[2001:db8::1]:443?security=tls&sni=a.example&type=tcp#7",
                "trojan://pass%20word%2F%40@example.com:443?sni=a.example&security=tls&type=ws&path=%2Fp&host=h.example#8",
                "ss://" + Base64.getUrlEncoder().encodeToString("aes-256-gcm:pa:ss/w?".getBytes()) + "@example.com:8388#9",
                "ss://" + Base64.getUrlEncoder().encodeToString("2022-blake3-aes-128-gcm:MTIzNDU2Nzg5MDEyMzQ1Ng==".getBytes())
                        + "@example.com:8388#10",
                "hysteria2://p%26w@example.com:443?sni=a.example&obfs=salamander&obfs-password=ob&insecure=1#11",
                "tuic://" + ID + ":pw@example.com:443?sni=a.example&alpn=h3&congestion_control=bbr&udp_relay_mode=native#12",
                "anytls://pw@example.com:443?sni=a.example&fp=chrome&insecure=1#13",
                "socks5://user:pa%3Ass@example.com:1080#14",
                start + "security=none&type=kcp&headerType=none#15",
                start + "security=none&type=tcp&packetEncoding=none#16",
                vmess);
        List<Server> servers = read(String.join("\n", links));
        assertEquals(links.size(), servers.size());
        CoreParser parser = new CoreParser(RealCore.path(), work);
        for (Server server : servers) {
            String link = Link.checked(server, parser).orElseThrow(() -> new AssertionError(server + "\n" + Link.of(server)));
            Server back = read(link).getFirst();
            assertEquals(server.name(), back.name());
        }
    }

    /** A link that quietly leaves something out would give somebody a server that does not work, or a less safe one. */
    @Test
    void noLinkWhenItWouldLoseSomething() {
        Server server = read("{\"outbounds\":[{\"type\":\"vless\",\"tag\":\"a\",\"server\":\"example.com\",\"server_port\":443,"
                + "\"uuid\":\"" + ID + "\",\"multiplex\":{\"enabled\":true,\"protocol\":\"h2mux\"}}]}").getFirst();
        assertTrue(Link.of(server).isPresent());
        assertTrue(Link.checked(server, new CoreParser(RealCore.path(), work)).isEmpty());
    }

    @Test
    void qrCode() {
        List<String> lines = Qr.lines("https://example.com/").orElseThrow();
        // 25 dots, and 2 light ones on each side.
        assertEquals(29, lines.getFirst().length());
        assertEquals(15, lines.size());
        assertEquals("█".repeat(29), lines.getFirst());
        assertTrue(lines.get(1).startsWith("██ ▄▄▄▄▄ "), lines.get(1));
        assertTrue(Qr.lines("x".repeat(5000)).isEmpty());
    }
}
