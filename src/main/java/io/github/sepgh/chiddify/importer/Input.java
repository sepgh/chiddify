package io.github.sepgh.chiddify.importer;

import java.util.List;

/** What the user or a provider gave us, once it is clear what it is. */
public sealed interface Input {

    /** An address to download servers from. The name may be null. */
    record Subscription(String url, String name) implements Input {}

    /** Things that each describe servers, and that the core can read in any combination. */
    record Entries(Format format, List<Entry> entries) implements Input {}

    /** @param label what to call it in a message, without credentials */
    record Entry(String label, String name, Object content) {}

    enum Format {
        /** Share links; the content is the link. */
        LINKS,
        /** Items of a Clash file's proxy list; the content is the item's text. */
        CLASH,
        /** Outbounds and endpoints of a sing-box file; the content is a map. */
        SING_BOX,
        /** Whole Xray configs, one for each server; the content is a map. */
        XRAY,
        /** One text that only the core understands. */
        OPAQUE
    }
}
