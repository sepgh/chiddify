package io.github.sepgh.chiddify.model;

import io.github.sepgh.chiddify.json.Json;
import java.util.Map;

/** An entry that could not be imported. The entry is a description without credentials. */
public record Rejected(String entry, String reason) {

    public Map<String, Object> toJson() {
        return Json.object("entry", entry, "reason", reason);
    }

    static Rejected fromJson(Map<String, Object> json) {
        return new Rejected(Json.string(json, "entry", ""), Json.string(json, "reason", ""));
    }
}
