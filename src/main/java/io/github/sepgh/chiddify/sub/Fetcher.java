package io.github.sepgh.chiddify.sub;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** Downloads a subscription. Error messages never contain its address, which works like a password. */
public class Fetcher {
    private static final int LARGEST = 20 * 1024 * 1024;
    private static final int MOST_REDIRECTS = 5;

    private final Duration bodyTime;

    public Fetcher() {
        this(Duration.ofSeconds(60));
    }

    /** @param bodyTime how long the answer's text may take */
    Fetcher(Duration bodyTime) {
        this.bodyTime = bodyTime;
    }

    public record Reply(String body, Map<String, String> headers) {}

    /** @param via an HTTP proxy, or null to connect directly */
    public Reply fetch(String url, String userAgent, InetSocketAddress via) throws IOException {
        Raw raw = download(url, userAgent, via);
        return new Reply(new String(raw.body(), StandardCharsets.UTF_8), raw.headers());
    }

    /** Any file, as it is. */
    public byte[] file(URI address, InetSocketAddress via) throws IOException {
        return download(address.toString(), Updater.USER_AGENT, via).body();
    }

    private record Raw(byte[] body, Map<String, String> headers) {}

    private Raw download(String url, String userAgent, InetSocketAddress via) throws IOException {
        HttpClient.Builder builder = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER).version(HttpClient.Version.HTTP_1_1);
        builder.proxy(via == null ? HttpClient.Builder.NO_PROXY : ProxySelector.of(via));
        try (HttpClient client = builder.build()) {
            URI uri = address(url);
            for (int i = 0; i <= MOST_REDIRECTS; i++) {
                HttpRequest.Builder request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20))
                        .header("User-Agent", userAgent).header("Accept", "*/*");
                if (uri.getUserInfo() != null) {
                    request.header("Authorization", "Basic " + Base64.getEncoder()
                            .encodeToString(uri.getUserInfo().getBytes(StandardCharsets.UTF_8)));
                }
                HttpResponse<InputStream> response = client.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
                try (InputStream in = response.body()) {
                    int status = response.statusCode();
                    if (status >= 300 && status < 400 && response.headers().firstValue("location").isPresent()) {
                        uri = address(uri.resolve(encoded(response.headers().firstValue("location").get())).toString());
                        continue;
                    }
                    if (status != 200) {
                        throw new IOException("the provider answered with error " + status);
                    }
                    Map<String, String> headers = new HashMap<>();
                    response.headers().map().forEach((k, v) -> headers.put(k.toLowerCase(Locale.ROOT), utf8(v.getFirst())));
                    return new Raw(read(in), headers);
                }
            }
            throw new IOException("the provider redirects too often");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        } catch (java.net.http.HttpTimeoutException e) {
            throw new IOException("the provider did not answer in time");
        } catch (java.net.ConnectException | java.nio.channels.UnresolvedAddressException e) {
            throw new IOException("cannot reach the provider");
        } catch (javax.net.ssl.SSLException e) {
            throw new IOException("the provider's certificate or encryption is not valid");
        } catch (IllegalArgumentException e) {
            throw new IOException("the subscription address is not valid");
        }
    }

    private static URI address(String url) throws IOException {
        try {
            URI uri = new URI(encoded(url));
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (uri.getHost() == null || !(scheme.equals("http") || scheme.equals("https"))) {
                throw new IOException("the subscription address is not a web address");
            }
            return uri;
        } catch (URISyntaxException e) {
            throw new IOException("the subscription address is not valid");
        }
    }

    /** Real addresses contain spaces, quotes and letters that a strict URI does not allow. */
    private static String encoded(String url) {
        StringBuilder out = new StringBuilder();
        url.strip().codePoints().forEach(c -> {
            if (c <= 0x20 || c > 0x7e || "\"<>\\^`{|}".indexOf(c) >= 0) {
                for (byte b : Character.toString(c).getBytes(StandardCharsets.UTF_8)) {
                    out.append(String.format("%%%02X", b & 0xff));
                }
            } else {
                out.append((char) c);
            }
        });
        return out.toString();
    }

    /** Header bytes arrive as Latin-1, but providers send UTF-8. */
    private static String utf8(String header) {
        byte[] bytes = header.getBytes(StandardCharsets.ISO_8859_1);
        String text = new String(bytes, StandardCharsets.UTF_8);
        return text.contains("\ufffd") ? header : text;
    }

    private byte[] read(InputStream in) throws IOException {
        AtomicBoolean late = new AtomicBoolean();
        Thread clock = Thread.ofVirtual().start(() -> {
            try {
                Thread.sleep(bodyTime);
                late.set(true);
                in.close();
            } catch (InterruptedException | IOException e) {
                // The text arrived, or reading it fails by itself.
            }
        });
        try {
            byte[] text = readAll(in);
            if (!late.get()) {
                return text;
            }
        } catch (IOException e) {
            if (!late.get()) {
                throw e;
            }
        } finally {
            clock.interrupt();
        }
        throw new IOException("the provider did not send everything in time");
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] part = new byte[16384];
        for (int n; (n = in.read(part)) >= 0;) {
            out.write(part, 0, n);
            if (out.size() > LARGEST) {
                throw new IOException("the answer is too large");
            }
        }
        return out.toByteArray();
    }
}
