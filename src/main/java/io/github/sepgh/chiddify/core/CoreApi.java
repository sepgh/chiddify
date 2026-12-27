package io.github.sepgh.chiddify.core;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.Text;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.json.JsonException;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.function.Consumer;

/** Talks to a running core. */
public final class CoreApi implements AutoCloseable {
    private final Endpoint endpoint;
    private final HttpClient client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY)
            .version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(3)).build();

    public CoreApi(Endpoint endpoint) {
        this.endpoint = endpoint;
    }

    /** Bytes for each second, up and down. */
    public record Speed(long up, long down) {}

    /** Bytes since the core started. */
    public record Totals(long up, long down, int connections) {}

    /** @param through the id of the server or group, or "direct" */
    public record Connection(String id, String host, long port, String network, String program, String through, long up,
            long down, String start) {}

    public boolean ready() {
        try {
            return send("GET", "/version", null, 2).statusCode() == 200;
        } catch (IOException e) {
            return false;
        }
    }

    public void select(String id) {
        expect("PUT", "/proxies/" + CoreConfig.SELECT, Json.object("name", id));
    }

    public void mode(String mode) {
        expect("PATCH", "/configs", Json.object("mode", CoreConfig.apiMode(mode)));
    }

    /** The server that carries the traffic now, when {@code id} is a group; otherwise the same id. */
    public String current(String id) {
        Map<String, Object> proxy = expect("GET", "/proxies/" + id, null);
        return Json.string(proxy, "now", id);
    }

    public Speed speed() {
        try {
            HttpRequest request = request("/traffic", 5).GET().build();
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (BufferedReader lines = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                Map<String, Object> sample = Json.parseObject(lines.readLine());
                return new Speed(Json.number(sample, "up", 0), Json.number(sample, "down", 0));
            }
        } catch (IOException | JsonException e) {
            throw lost();
        } catch (InterruptedException e) {
            throw interrupted();
        }
    }

    /** Passes on a sample every second, until the core ends or this is closed. */
    public void speeds(Consumer<Speed> sample) {
        try {
            HttpResponse<InputStream> response = client.send(request("/traffic", 5).GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            try (BufferedReader lines = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                for (String line; (line = lines.readLine()) != null;) {
                    Map<String, Object> speed = Json.parseObject(line);
                    sample.accept(new Speed(Json.number(speed, "up", 0), Json.number(speed, "down", 0)));
                }
            }
        } catch (IOException | JsonException e) {
            throw lost();
        } catch (InterruptedException e) {
            throw interrupted();
        }
    }

    public Totals totals() {
        Map<String, Object> answer = expect("GET", "/connections", null);
        return new Totals(Json.number(answer, "uploadTotal", 0), Json.number(answer, "downloadTotal", 0),
                Json.maps(answer, "connections").size());
    }

    public List<Connection> connections() {
        List<Connection> all = new ArrayList<>();
        for (Map<String, Object> c : Json.maps(expect("GET", "/connections", null), "connections")) {
            Map<String, Object> about = Json.asMap(c.get("metadata"));
            if (about == null) {
                continue;
            }
            String host = Json.string(about, "host", "");
            List<?> chain = c.get("chains") instanceof List<?> l ? l : List.of();
            // Sites and programs choose these texts. The core writes the user behind the program.
            all.add(new Connection(Json.string(c, "id", ""),
                    Text.name(host.isEmpty() ? Json.string(about, "destinationIP", "") : host),
                    Long.parseLong("0" + Json.string(about, "destinationPort", "").replaceAll("\\D", "")), Json.string(about, "network", ""),
                    Text.name(Json.string(about, "processPath", "").replaceFirst(" \\([^()]*\\)$", "").replaceFirst("^.*/", "")),
                    chain.isEmpty() ? "" : String.valueOf(chain.getFirst()), Json.number(c, "upload", 0),
                    Json.number(c, "download", 0), Json.string(c, "start", "")));
        }
        return all;
    }

    /** @param id a connection's id, or "" for all */
    public void closeConnection(String id) {
        expect("DELETE", "/connections" + (id.isEmpty() ? "" : "/" + id), null);
    }

    /** Milliseconds for one request through the server, or empty when it does not answer. */
    public OptionalLong delay(String id, String url, int milliseconds) {
        try {
            HttpResponse<String> response = send("GET", "/proxies/" + id + "/delay?timeout=" + milliseconds + "&url="
                    + URLEncoder.encode(url, StandardCharsets.UTF_8), null, milliseconds / 1000 + 5);
            long delay = response.statusCode() == 200 ? Json.number(Json.parseObject(response.body()), "delay", 0) : 0;
            return delay > 0 ? OptionalLong.of(delay) : OptionalLong.empty();
        } catch (IOException | JsonException e) {
            return OptionalLong.empty();
        }
    }

    private Map<String, Object> expect(String method, String path, Map<String, Object> body) {
        try {
            HttpResponse<String> response = send(method, path, body, 10);
            if (response.statusCode() / 100 != 2) {
                throw new Failure("the core refused a request (" + method + " " + path.replaceFirst("\\?.*", "") + ": "
                        + response.statusCode() + ")");
            }
            return response.body().isBlank() ? Json.object() : Json.parseObject(response.body());
        } catch (IOException | JsonException e) {
            throw lost();
        }
    }

    private HttpResponse<String> send(String method, String path, Map<String, Object> body, int seconds) throws IOException {
        HttpRequest.BodyPublisher publisher = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(Json.write(body));
        try {
            return client.send(request(path, seconds).method(method, publisher).build(), HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            throw interrupted();
        }
    }

    private HttpRequest.Builder request(String path, int seconds) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + endpoint.port() + path))
                .timeout(Duration.ofSeconds(seconds)).header("Authorization", "Bearer " + endpoint.secret());
    }

    private static Failure lost() {
        return new Failure("the core does not answer; try: chiddify restart");
    }

    private static Failure interrupted() {
        Thread.currentThread().interrupt();
        return new Failure("interrupted");
    }

    @Override
    public void close() {
        client.shutdownNow();
    }
}
