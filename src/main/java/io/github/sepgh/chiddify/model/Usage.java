package io.github.sepgh.chiddify.model;

import io.github.sepgh.chiddify.json.Json;
import java.util.Map;

/** Traffic in bytes and expiry in seconds since 1970, as a provider reports them. -1 is unknown, total 0 is unlimited. */
public record Usage(long upload, long download, long total, long expire) {

    public long used() {
        return Math.max(upload, 0) + Math.max(download, 0);
    }

    public Map<String, Object> toJson() {
        return Json.object("upload", upload, "download", download, "total", total, "expire", expire);
    }

    static Usage fromJson(Map<String, Object> json) {
        return json == null ? null : new Usage(Json.number(json, "upload", -1), Json.number(json, "download", -1),
                Json.number(json, "total", -1), Json.number(json, "expire", -1));
    }
}
