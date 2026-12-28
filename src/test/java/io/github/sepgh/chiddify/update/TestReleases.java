package io.github.sepgh.chiddify.update;

import com.sun.net.httpserver.HttpServer;
import io.github.sepgh.chiddify.json.Json;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** A releases page on this computer, with a key of its own. */
public final class TestReleases implements AutoCloseable {
    public final KeyPair pair = pair();
    public final List<String> keys = List.of(text(pair()), text(pair));
    public final Map<String, byte[]> files = new ConcurrentHashMap<>();
    public final HttpServer http;
    public final String url;

    public TestReleases() throws IOException {
        http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        url = "http://127.0.0.1:" + http.getAddress().getPort() + "/r";
        http.createContext("/", exchange -> {
            byte[] body = files.get(exchange.getRequestURI().getPath().substring(2));
            exchange.sendResponseHeaders(body == null ? 404 : 200, body == null ? -1 : body.length);
            if (body != null) {
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        http.start();
    }

    @Override
    public void close() {
        http.stop(0);
    }

    static KeyPair pair() {
        try {
            return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static String text(KeyPair pair) {
        return Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
    }

    static byte[] sign(KeyPair pair, byte[] text) {
        try {
            Signature signature = Signature.getInstance("Ed25519");
            signature.initSign(pair.getPrivate());
            signature.update(text);
            return signature.sign();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] content(String version) {
        return ("package " + version + " ").repeat(9000).getBytes(StandardCharsets.UTF_8);
    }

    static Map<String, Object> fields(String version) {
        byte[] content = content(version);
        try {
            String sum = Checksum.copy(new ByteArrayInputStream(content), OutputStream.nullOutputStream(), content.length);
            return Json.object("format", 1L, "name", "chiddify", "version", version, "date", "2027-01-02", "core", "6.2.1",
                    "size", (long) content.length, "sha256", sum, "rpm",
                    Json.object("size", (long) content.length, "sha256", sum), "notes", "- One\n- Two \u001b[31mred");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    Release release(String version) {
        return release(version, PackageKind.here());
    }

    Release release(String version, PackageKind kind) {
        byte[] json = Json.write(fields(version)).getBytes(StandardCharsets.UTF_8);
        return Release.verified(json, sign(pair, json), keys, kind);
    }

    /** Publishes a version, which also becomes the newest one. */
    public Release publish(String version) {
        Release release = release(version);
        for (String place : List.of("/latest/download/", "/download/v" + version + "/")) {
            files.put(place + Release.JSON, release.json());
            files.put(place + Release.SIGNATURE, release.signature());
            for (PackageKind kind : PackageKind.values()) {
                files.put(place + kind.file(version), content(version));
            }
        }
        return release;
    }
}
