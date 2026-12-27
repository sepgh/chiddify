package io.github.sepgh.chiddify.model;

import io.github.sepgh.chiddify.json.Json;
import java.util.List;
import java.util.Map;

/**
 * A subscription, or servers that were added by hand.
 *
 * @param url the subscription's address, or null
 * @param userAgent the user agent set by the user, or null
 * @param intervalHours hours between automatic updates, 0 for none
 * @param updated when the servers last changed, in seconds since 1970
 * @param checked when an update was last tried
 * @param problem why the last update failed, or null
 */
public record Profile(String id, String name, String url, String userAgent, long intervalHours, boolean enabled,
        List<Server> servers, List<Rejected> rejected, Usage usage, String supportUrl, String webPage, long updated,
        long checked, String problem) {

    public boolean subscription() {
        return url != null;
    }

    public List<Server> visible() {
        return servers.stream().filter(s -> !s.helper()).toList();
    }

    public Profile withName(String value) {
        return new Profile(id, value, url, userAgent, intervalHours, enabled, servers, rejected, usage, supportUrl,
                webPage, updated, checked, problem);
    }

    public Profile withServers(List<Server> value) {
        return new Profile(id, name, url, userAgent, intervalHours, enabled, value, rejected, usage, supportUrl,
                webPage, updated, checked, problem);
    }

    public Profile withProblem(String value, long when) {
        return new Profile(id, name, url, userAgent, intervalHours, enabled, servers, rejected, usage, supportUrl,
                webPage, updated, when, value);
    }

    public Profile withEnabled(boolean value) {
        return new Profile(id, name, url, userAgent, intervalHours, value, servers, rejected, usage, supportUrl,
                webPage, updated, checked, problem);
    }

    public Map<String, Object> toJson() {
        Map<String, Object> json = Json.object("id", id, "name", name);
        if (url != null) {
            json.put("url", url);
        }
        if (userAgent != null) {
            json.put("user_agent", userAgent);
        }
        json.put("interval_hours", intervalHours);
        json.put("enabled", enabled);
        if (usage != null) {
            json.put("usage", usage.toJson());
        }
        if (supportUrl != null) {
            json.put("support_url", supportUrl);
        }
        if (webPage != null) {
            json.put("web_page", webPage);
        }
        json.put("updated", updated);
        json.put("checked", checked);
        if (problem != null) {
            json.put("problem", problem);
        }
        json.put("rejected", rejected.stream().map(Rejected::toJson).toList());
        json.put("servers", servers.stream().map(Server::toJson).toList());
        return json;
    }

    static Profile fromJson(Map<String, Object> json) {
        return new Profile(Json.string(json, "id", ""), Json.string(json, "name", ""), Json.string(json, "url", null),
                Json.string(json, "user_agent", null), Json.number(json, "interval_hours", 0),
                Json.bool(json, "enabled", true), Json.maps(json, "servers").stream().map(Server::fromJson).toList(),
                Json.maps(json, "rejected").stream().map(Rejected::fromJson).toList(),
                Usage.fromJson(Json.asMap(json.get("usage"))), Json.string(json, "support_url", null),
                Json.string(json, "web_page", null), Json.number(json, "updated", 0), Json.number(json, "checked", 0),
                Json.string(json, "problem", null));
    }
}
