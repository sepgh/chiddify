package io.github.sepgh.chiddify.model;

import io.github.sepgh.chiddify.json.Json;
import java.util.Map;

/**
 * One server. {@code outbound} is the core's own description of it, without a tag; WireGuard is an
 * endpoint and not an outbound for the core.
 *
 * @param detour id of the server this one connects through, or null
 * @param helper true when it only exists as another server's detour
 */
public record Server(String id, String name, boolean endpoint, Map<String, Object> outbound, String detour,
        boolean helper, boolean favourite) {

    public String type() {
        return Json.string(outbound, "type", "");
    }

    public String host() {
        String host = Json.string(outbound, "server", "");
        if (host.isEmpty()) {
            var peers = Json.maps(outbound, "peers");
            host = peers.isEmpty() ? "" : Json.string(peers.getFirst(), "address", "");
        }
        return host;
    }

    public long port() {
        long port = Json.number(outbound, "server_port", 0);
        if (port == 0) {
            var peers = Json.maps(outbound, "peers");
            port = peers.isEmpty() ? 0 : Json.number(peers.getFirst(), "port", 0);
        }
        return port;
    }

    /** What carries the traffic, such as "reality tcp" or "tls ws". */
    public String transport() {
        Map<String, Object> tls = Json.asMap(outbound.get("tls"));
        Map<String, Object> carrier = Json.asMap(outbound.get("transport"));
        String security = "";
        if (tls != null && Json.bool(tls, "enabled", false)) {
            Map<String, Object> reality = Json.asMap(tls.get("reality"));
            security = reality != null && Json.bool(reality, "enabled", false) ? "reality" : "tls";
        }
        String over = carrier == null ? "" : Json.string(carrier, "type", "");
        if (over.isEmpty()) {
            over = switch (type()) {
                case "vless", "vmess", "trojan" -> "tcp";
                default -> "";
            };
        }
        return (security + " " + over).strip();
    }

    public Server withName(String value) {
        return new Server(id, value, endpoint, outbound, detour, helper, favourite);
    }

    public Server withDetour(String value) {
        return new Server(id, name, endpoint, outbound, value, helper, favourite);
    }

    public Server withFavourite(boolean value) {
        return new Server(id, name, endpoint, outbound, detour, helper, value);
    }

    public Map<String, Object> toJson() {
        Map<String, Object> json = Json.object("id", id, "name", name);
        if (endpoint) {
            json.put("endpoint", true);
        }
        if (detour != null) {
            json.put("detour", detour);
        }
        if (helper) {
            json.put("helper", true);
        }
        if (favourite) {
            json.put("favourite", true);
        }
        json.put("outbound", outbound);
        return json;
    }

    static Server fromJson(Map<String, Object> json) {
        Map<String, Object> outbound = Json.asMap(json.get("outbound"));
        return new Server(Json.string(json, "id", ""), Json.string(json, "name", ""),
                Json.bool(json, "endpoint", false), outbound == null ? Json.object() : outbound,
                Json.string(json, "detour", null), Json.bool(json, "helper", false),
                Json.bool(json, "favourite", false));
    }
}
