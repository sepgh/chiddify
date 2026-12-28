package io.github.sepgh.chiddify.share;

import io.github.sepgh.chiddify.importer.CoreParser;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.model.Server;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Writes a server as the link that other apps read. Links cannot say everything, so {@link #checked} reads the link back
 * with the core and only gives it out when the same server comes back.
 */
public final class Link {
    private Link() {}

    /** The link, or empty when a link cannot describe this server. */
    public static Optional<String> checked(Server server, CoreParser parser) {
        Optional<String> link = server.detour() != null ? Optional.empty() : of(server);
        return link.filter(l -> {
            try {
                Map<String, Object> config = parser.parse(l);
                List<Map<String, Object>> found = new ArrayList<>(Json.maps(config, server.endpoint() ? "endpoints" : "outbounds"));
                found.removeIf(o -> !Json.string(o, "type", "").equals(server.type()));
                return found.size() == 1 && tidy(server.type(), found.getFirst()).equals(tidy(server.type(), server.outbound()));
            } catch (CoreParser.Refused e) {
                return false;
            }
        });
    }

    /** Without the values that mean the same as nothing. */
    private static Map<String, Object> tidy(String type, Map<String, Object> outbound) {
        Map<String, Object> result = new LinkedHashMap<>();
        outbound.forEach((key, value) -> {
            Object kept = value instanceof Map<?, ?> ? tidy("", Json.asMap(value))
                    : value instanceof List<?> list && list.size() == 1 ? list.getFirst() : value;
            if (kept != null && !kept.equals("") && !kept.equals(false) && !kept.equals(Map.of()) && !kept.equals(List.of())
                    && !key.equals("tag")) {
                result.put(key, kept);
            }
        });
        if (type.equals("vless")) {
            // Nothing at all means xudp, and an empty text means none.
            Object packets = outbound.containsKey("packet_encoding") ? outbound.get("packet_encoding") : "xudp";
            result.put("packet_encoding", packets == null ? "xudp" : packets);
        }
        return result;
    }

    /** A link that may leave something out. */
    static Optional<String> of(Server server) {
        Map<String, Object> o = server.outbound();
        String host = server.host().contains(":") ? "[" + server.host() + "]" : server.host();
        String place = host + ":" + server.port();
        String name = "#" + encoded(server.name());
        Map<String, String> query = new LinkedHashMap<>();
        return Optional.ofNullable(switch (server.type()) {
            case "vless" -> {
                query.put("encryption", "none");
                query.put("flow", text(o, "flow"));
                query.put("packetEncoding", !o.containsKey("packet_encoding") || "xudp".equals(o.get("packet_encoding")) ? ""
                        : text(o, "packet_encoding").isEmpty() ? "none" : text(o, "packet_encoding"));
                carrier(o, query, "none");
                yield "vless://" + encoded(text(o, "uuid")) + "@" + place + query(query) + name;
            }
            case "trojan" -> {
                carrier(o, query, "none");
                yield "trojan://" + encoded(text(o, "password")) + "@" + place + query(query) + name;
            }
            case "vmess" -> vmess(server, o);
            case "shadowsocks" -> {
                String plugin = text(o, "plugin");
                query.put("plugin", plugin.isEmpty() ? "" : plugin + (text(o, "plugin_opts").isEmpty() ? "" : ";" + text(o, "plugin_opts")));
                yield "ss://" + base64((text(o, "method") + ":" + text(o, "password"))) + "@" + place + query(query) + name;
            }
            case "hysteria2" -> {
                tls(o, query);
                Map<String, Object> obfs = map(o, "obfs");
                query.put("obfs", text(obfs, "type"));
                query.put("obfs-password", text(obfs, "password"));
                yield "hysteria2://" + encoded(text(o, "password")) + "@" + place + query(query) + name;
            }
            case "tuic" -> {
                tls(o, query);
                if (query.remove("insecure") != null) {
                    query.put("allow_insecure", "1");
                }
                query.put("congestion_control", text(o, "congestion_control"));
                query.put("udp_relay_mode", text(o, "udp_relay_mode"));
                yield "tuic://" + encoded(text(o, "uuid")) + ":" + encoded(text(o, "password")) + "@" + place + query(query) + name;
            }
            case "anytls" -> {
                tls(o, query);
                yield "anytls://" + encoded(text(o, "password")) + "@" + place + query(query) + name;
            }
            case "socks" -> "socks5://" + (text(o, "username").isEmpty() ? "" : encoded(text(o, "username")) + ":"
                    + encoded(text(o, "password")) + "@") + place + name;
            default -> null;
        });
    }

    private static String vmess(Server server, Map<String, Object> o) {
        Map<String, String> query = new LinkedHashMap<>();
        carrier(o, query, "");
        String kind = query.getOrDefault("type", "tcp");
        String path = kind.equals("grpc") ? query.getOrDefault("serviceName", "") : query.getOrDefault("path", "");
        Map<String, Object> json = Json.object("v", "2", "ps", server.name(), "add", server.host(), "port",
                String.valueOf(server.port()), "id", text(o, "uuid"), "aid", String.valueOf(Json.number(o, "alter_id", 0)),
                "scy", text(o, "security").isEmpty() ? "auto" : text(o, "security"), "net", kind, "type",
                query.getOrDefault("headerType", kind.equals("grpc") ? "gun" : "none"), "host", query.getOrDefault("host", ""),
                "path", path, "tls", query.getOrDefault("security", ""), "sni", query.getOrDefault("sni", ""), "alpn",
                query.getOrDefault("alpn", ""), "fp", query.getOrDefault("fp", ""));
        if (query.containsKey("insecure")) {
            json.put("allowInsecure", "1");
        }
        return "vmess://" + Base64.getEncoder().encodeToString(Json.write(json).getBytes(StandardCharsets.UTF_8));
    }

    /** What carries the traffic, in the words that links of Xray use. */
    private static void carrier(Map<String, Object> o, Map<String, String> query, String plain) {
        Map<String, Object> tls = map(o, "tls");
        Map<String, Object> reality = map(tls, "reality");
        boolean secure = Json.bool(tls, "enabled", false);
        query.put("security", !secure ? plain : Json.bool(reality, "enabled", false) ? "reality" : "tls");
        tls(o, query);
        if (query.remove("insecure") != null) {
            query.put("allowInsecure", "1");
            query.put("insecure", "1");
        }
        query.put("pbk", text(reality, "public_key"));
        query.put("sid", text(reality, "short_id"));
        Map<String, Object> transport = map(o, "transport");
        String type = text(transport, "type");
        query.put("type", type.isEmpty() || type.equals("http") ? "tcp" : type.equals("mkcp") ? "kcp" : type);
        if (type.equals("http")) {
            query.put("headerType", "http");
        }
        String early = text(transport, "max_early_data");
        String path = text(transport, "path");
        query.put("path", path + (early.isEmpty() || early.equals("0") ? "" : (path.contains("?") ? "&" : "?") + "ed=" + early));
        String host = text(transport, "host");
        query.put("host", host.isEmpty() ? text(map(transport, "headers"), "Host") : host);
        query.put("serviceName", text(transport, "service_name"));
        query.put("mode", text(transport, "mode"));
        query.values().removeIf(String::isEmpty);
    }

    private static void tls(Map<String, Object> o, Map<String, String> query) {
        Map<String, Object> tls = map(o, "tls");
        query.put("sni", text(tls, "server_name"));
        query.put("fp", text(map(tls, "utls"), "fingerprint"));
        query.put("alpn", tls.get("alpn") instanceof List<?> list ? String.join(",", list.stream().map(String::valueOf).toList())
                : text(tls, "alpn"));
        if (Json.bool(tls, "insecure", false)) {
            query.put("insecure", "1");
        }
    }

    private static String query(Map<String, String> query) {
        StringBuilder text = new StringBuilder();
        query.forEach((key, value) -> {
            if (value != null && !value.isEmpty()) {
                text.append(text.isEmpty() ? "?" : "&").append(key).append('=').append(encoded(value));
            }
        });
        return text.toString();
    }

    private static Map<String, Object> map(Map<String, Object> json, String key) {
        Map<String, Object> found = Json.asMap(json.get(key));
        return found == null ? Map.of() : found;
    }

    private static String text(Map<String, Object> json, String key) {
        Object value = json.get(key);
        return value instanceof String || value instanceof Number ? value.toString() : "";
    }

    private static String base64(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    /** Everything but letters, digits and -._~ as %XX. */
    private static String encoded(String text) {
        StringBuilder out = new StringBuilder();
        for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xff);
            if (c < 0x80 && (Character.isLetterOrDigit(c) || "-._~".indexOf(c) >= 0)) {
                out.append(c);
            } else {
                out.append(String.format("%%%02X", b & 0xff));
            }
        }
        return out.toString();
    }
}
