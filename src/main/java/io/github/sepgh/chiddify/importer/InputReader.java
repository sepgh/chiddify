package io.github.sepgh.chiddify.importer;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.Text;
import io.github.sepgh.chiddify.importer.Input.Entries;
import io.github.sepgh.chiddify.importer.Input.Entry;
import io.github.sepgh.chiddify.importer.Input.Format;
import io.github.sepgh.chiddify.importer.Input.Subscription;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.json.JsonException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds out what a pasted text, a file or a subscription's answer is. */
public final class InputReader {
    private static final Pattern SCHEME = Pattern.compile("^([A-Za-z][A-Za-z0-9+.-]*)://");
    private static final Set<String> APPS =
            Set.of("hiddify", "clash", "clashmeta", "mihomo", "sing-box", "v2ray", "v2rayn", "v2rayng");
    private static final Pattern CLASH_LIST = Pattern.compile("(?m)^(?:proxies|\"proxies\")\\s*:");
    private static final String QUOTED = "\"(?:[^\"\\\\]|\\\\.)*\"|'(?:[^']|'')*'";
    /** The name in an item of one key on each line; group 1 is the text before the key. */
    private static final Pattern CLASH_LINE = Pattern.compile("(?m)^([ \\t-]*)[\"']?name[\"']?[ \\t]*:[ \\t]*(?<name>" + QUOTED
            + "|[^\\r\\n]*?)[ \\t]*(?:[ \\t]#.*)?$");
    /** The name in an item in braces. */
    private static final Pattern CLASH_BRACES =
            Pattern.compile("(?:^|[\\s{,])[\"']?name[\"']?\\s*:\\s*(?<name>" + QUOTED + "|[^,}\\r\\n]+)");
    /** Outbounds that are not servers, in sing-box and in Xray. */
    private static final Set<String> NOT_SERVERS = Set.of("direct", "block", "dns", "selector", "urltest", "freedom",
            "blackhole", "loopback", "bypass", "fallback");

    private InputReader() {}

    static boolean isServerType(String type) {
        return !NOT_SERVERS.contains(type);
    }

    public static Input read(String text) {
        return read(text, 0);
    }

    private static Input read(String raw, int depth) {
        String text = raw.startsWith("\ufeff") ? raw.substring(1).strip() : raw.strip();
        if (text.isEmpty()) {
            throw new Failure("there is nothing to import");
        }
        if (depth > 4) {
            throw new Failure("this link is wrapped in too many others");
        }
        if (text.indexOf('\n') < 0) {
            Optional<Input> single = address(text, depth);
            if (single.isPresent()) {
                return single.get();
            }
        }
        if (text.startsWith("henc://") || text.contains("\"_enc\"")) {
            throw new Failure("this config is encrypted by its provider; chiddify cannot use these yet");
        }
        if (text.startsWith("{") || text.startsWith("[{")
                || (text.startsWith("[") && text.substring(1).stripLeading().startsWith("{"))) {
            return json(text);
        }
        if (CLASH_LIST.matcher(text).find()) {
            return clash(text);
        }
        if (text.contains("[Interface]") && text.contains("[Peer]")) {
            return new Entries(Format.OPAQUE, List.of(new Entry("WireGuard file", "WireGuard", text)));
        }
        if (!text.contains("://")) {
            Optional<String> decoded = Text.base64(text);
            if (decoded.isPresent() && looksUseful(decoded.get())) {
                return read(decoded.get(), depth + 1);
            }
            throw new Failure("this is not a link, a subscription or a config that chiddify knows");
        }
        return links(text);
    }

    private static boolean looksUseful(String text) {
        return text.contains("://") || text.contains("proxies:") || text.stripLeading().startsWith("{")
                || text.stripLeading().startsWith("[");
    }

    /** A subscription address, plain or inside a link for another app. */
    private static Optional<Input> address(String text, int depth) {
        Matcher matcher = SCHEME.matcher(text);
        if (!matcher.find()) {
            return Optional.empty();
        }
        String scheme = matcher.group(1).toLowerCase(Locale.ROOT);
        String rest = text.substring(matcher.end());
        if (scheme.equals("http") || scheme.equals("https")) {
            int hash = text.indexOf('#');
            String name = hash < 0 ? null : emptyToNull(Text.name(Text.percentDecode(text.substring(hash + 1))));
            return Optional.of(new Subscription(hash < 0 ? text : text.substring(0, hash), name));
        }
        if (scheme.equals("sub")) {
            return Text.base64(cut(rest, '#')).filter(s -> s.startsWith("http"))
                    .map(s -> named(read(s, depth + 1), after(rest, '#')));
        }
        if (!APPS.contains(scheme)) {
            return Optional.empty();
        }
        String inner;
        String name = null;
        int query = rest.indexOf('?');
        String path = query < 0 ? rest : rest.substring(0, query);
        if (query >= 0 && !path.contains(":/") && parameter(rest.substring(query + 1), "url") != null) {
            String parameters = rest.substring(query + 1);
            inner = Text.percentDecode(parameter(cut(parameters, '#'), "url"));
            name = parameter(cut(parameters, '#'), "name");
            if (name == null) {
                name = after(parameters, '#');
            }
        } else if (rest.indexOf('/') >= 0) {
            inner = rest.substring(rest.indexOf('/') + 1);
            if (!inner.contains("://") && inner.toLowerCase(Locale.ROOT).contains("%3a%2f%2f")) {
                inner = Text.percentDecode(inner);
            }
        } else {
            inner = "";
        }
        if (inner.isBlank()) {
            throw new Failure("this " + scheme + ":// link holds no address");
        }
        return Optional.of(named(read(inner, depth + 1), name));
    }

    private static Input named(Input input, String name) {
        String clean = name == null ? null : emptyToNull(Text.name(Text.percentDecode(name)));
        return clean != null && input instanceof Subscription s ? new Subscription(s.url(), clean) : input;
    }

    private static String parameter(String query, String name) {
        for (String part : query.split("&")) {
            if (part.startsWith(name + "=")) {
                return part.substring(name.length() + 1);
            }
        }
        return null;
    }

    private static Input links(String text) {
        List<Entry> entries = new ArrayList<>();
        int number = 0;
        for (String line : text.split("\\R")) {
            number++;
            String link = line.strip();
            if (link.isEmpty() || link.startsWith("#") || link.startsWith("//")) {
                continue;
            }
            Matcher matcher = SCHEME.matcher(link);
            String scheme = matcher.find() ? matcher.group(1).toLowerCase(Locale.ROOT) : "";
            String name = linkName(scheme, link);
            String label = "line " + number + ": " + (scheme.isEmpty() ? "not a link" : scheme)
                    + (name.isEmpty() ? "" : " \"" + name + "\"");
            entries.add(new Entry(label, name, link));
        }
        if (entries.isEmpty()) {
            throw new Failure("there is nothing to import");
        }
        return new Entries(Format.LINKS, entries);
    }

    private static String linkName(String scheme, String link) {
        if (scheme.equals("vmess")) {
            Optional<Map<String, Object>> config = vmess(link);
            if (config.isPresent()) {
                return Text.name(String.valueOf(config.get().getOrDefault("ps", "")));
            }
        }
        String fragment = after(link, '#');
        return fragment == null ? "" : Text.name(Text.percentDecode(fragment));
    }

    /** The same link with another name, so that the core's answer can be matched to it. */
    static String rename(String link, String name) {
        if (link.toLowerCase(Locale.ROOT).startsWith("vmess://")) {
            Optional<Map<String, Object>> config = vmess(link);
            if (config.isPresent()) {
                config.get().put("ps", name);
                return "vmess://" + Base64.getEncoder()
                        .encodeToString(Json.write(config.get()).getBytes(StandardCharsets.UTF_8));
            }
        }
        return cut(link, '#') + "#" + name;
    }

    private static Optional<Map<String, Object>> vmess(String link) {
        try {
            return Text.base64(cut(link.substring(link.indexOf("://") + 3), '#')).map(Json::parseObject);
        } catch (JsonException e) {
            return Optional.empty();
        }
    }

    private static Input json(String text) {
        Object parsed;
        try {
            parsed = Json.parse(text);
        } catch (JsonException e) {
            throw new Failure(e.getMessage());
        }
        List<Entry> xray = new ArrayList<>();
        Map<String, Object> root = Json.asMap(parsed);
        if (root == null) {
            for (Object item : Json.asList(parsed)) {
                Map<String, Object> config = Json.asMap(item);
                if (config != null && isXray(config)) {
                    xray.add(xrayEntry(config, xray.size() + 1));
                }
            }
            if (xray.isEmpty()) {
                throw new Failure("this JSON list holds no configs that chiddify knows");
            }
            return new Entries(Format.XRAY, xray);
        }
        if (isXray(root)) {
            return new Entries(Format.XRAY, List.of(xrayEntry(root, 1)));
        }
        List<Entry> entries = new ArrayList<>();
        Map<String, Map<String, Object>> all = new HashMap<>();
        for (String key : List.of("outbounds", "endpoints")) {
            Json.maps(root, key).forEach(o -> all.putIfAbsent(Json.string(o, "tag", ""), o));
        }
        for (String key : List.of("outbounds", "endpoints")) {
            for (Map<String, Object> outbound : Json.maps(root, key)) {
                String type = Json.string(outbound, "type", "");
                if (isServerType(type)) {
                    withoutGroups(outbound, all);
                    String tag = Json.string(outbound, "tag", "");
                    Map<String, Object> content = Json.object(key, outbound);
                    // The tag as it is, because other entries refer to it.
                    entries.add(new Entry(Text.name(type) + " \"" + Text.name(tag) + "\"", tag, content));
                }
            }
        }
        if (!entries.isEmpty()) {
            return new Entries(Format.SING_BOX, entries);
        }
        if (!Json.maps(root, "servers").isEmpty()) {
            return sip008(root);
        }
        throw new Failure("this JSON holds no servers");
    }

    /** A server may connect through a group. The group's first choice takes its place, and "direct" is no detour. */
    private static void withoutGroups(Map<String, Object> outbound, Map<String, Map<String, Object>> all) {
        for (int i = 0; i < 10; i++) {
            Map<String, Object> target = all.get(Json.string(outbound, "detour", ""));
            String type = target == null ? "" : Json.string(target, "type", "");
            if (type.equals("direct")) {
                outbound.remove("detour");
            } else if (type.equals("selector") || type.equals("urltest")) {
                List<Object> members = Json.asList(target.get("outbounds"));
                String first = Json.string(target, "default", members == null || members.isEmpty() ? ""
                        : String.valueOf(members.getFirst()));
                outbound.put("detour", first.isEmpty() ? "an empty group" : first);
            } else {
                return;
            }
        }
    }

    private static boolean isXray(Map<String, Object> config) {
        return Json.maps(config, "outbounds").stream().anyMatch(o -> o.containsKey("protocol"));
    }

    private static Entry xrayEntry(Map<String, Object> config, int number) {
        String name = Text.name(Json.string(config, "remarks", ""));
        return new Entry("config " + number + (name.isEmpty() ? "" : " \"" + name + "\""), name, config);
    }

    /** Shadowsocks' own subscription format, which the core does not read. */
    private static Input sip008(Map<String, Object> root) {
        List<Entry> entries = new ArrayList<>();
        for (Map<String, Object> server : Json.maps(root, "servers")) {
            String name = Text.name(Json.string(server, "remarks", ""));
            String secret = Json.string(server, "method", "") + ":" + Json.string(server, "password", "");
            String host = Json.string(server, "server", "");
            String link = "ss://" + Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(secret.getBytes(StandardCharsets.UTF_8)) + "@"
                    + (host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host) + ":"
                    + Json.number(server, "server_port", 0);
            String plugin = Json.string(server, "plugin", "");
            if (!plugin.isEmpty()) {
                String options = Json.string(server, "plugin_opts", "");
                link += "/?plugin=" + java.net.URLEncoder.encode(options.isEmpty() ? plugin : plugin + ";" + options,
                        StandardCharsets.UTF_8);
            }
            entries.add(new Entry("server " + (entries.size() + 1) + (name.isEmpty() ? "" : " \"" + name + "\""),
                    name, link));
        }
        return new Entries(Format.LINKS, entries);
    }

    /** Splits a Clash file's proxy list into its items without a YAML parser: the core reads the items themselves. */
    private static Input clash(String text) {
        Matcher start = CLASH_LIST.matcher(text);
        start.find();
        List<String> items = new ArrayList<>();
        StringBuilder item = null;
        int indent = -1;
        for (String line : text.substring(start.end()).split("\\R")) {
            String stripped = line.strip();
            if (stripped.isEmpty() || stripped.startsWith("#")) {
                continue;
            }
            int spaces = line.length() - line.stripLeading().length();
            boolean dash = stripped.startsWith("- ") || stripped.equals("-");
            if (indent < 0) {
                if (!dash) {
                    break;
                }
                indent = spaces;
            }
            if (dash && spaces == indent) {
                if (item != null) {
                    items.add(item.toString());
                }
                item = new StringBuilder(line).append('\n');
            } else if (spaces > indent) {
                item.append(line).append('\n');
            } else {
                break;
            }
        }
        if (item != null) {
            items.add(item.toString());
        }
        if (items.isEmpty()) {
            // A list on one line, or none at all: only the core can tell.
            return new Entries(Format.OPAQUE, List.of(new Entry("Clash file", "", text)));
        }
        List<Entry> entries = new ArrayList<>();
        for (String one : items) {
            Matcher matcher = clashName(one);
            String name = matcher == null ? "" : unquote(matcher.group("name").strip());
            entries.add(new Entry("proxy \"" + Text.name(name) + "\"", name, one));
        }
        return new Entries(Format.CLASH, entries);
    }

    /** A Clash item with another name; the core may change or drop a name that it uses itself. */
    static String renameClash(String item, String name) {
        Matcher matcher = clashName(item);
        return matcher == null ? item : item.substring(0, matcher.start("name")) + name + item.substring(matcher.end("name"));
    }

    private static Matcher clashName(String item) {
        String first = item.stripLeading().substring(1).stripLeading();
        if (first.startsWith("{")) {
            Matcher matcher = CLASH_BRACES.matcher(item);
            return matcher.find() ? matcher : null;
        }
        // Options inside others can be called "name" too, but they are further to the right.
        int start = item.length() - first.length();
        int column = start - item.lastIndexOf('\n', start - 1) - 1;
        Matcher matcher = CLASH_LINE.matcher(item);
        while (matcher.find()) {
            if (matcher.group(1).length() == column) {
                return matcher;
            }
        }
        return null;
    }

    private static String unquote(String s) {
        if (s.length() >= 2 && s.startsWith("'") && s.endsWith("'")) {
            return s.substring(1, s.length() - 1).replace("''", "'");
        }
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            String inner = s.substring(1, s.length() - 1);
            // YAML adds \UXXXXXXXX for emoji to JSON's escapes.
            inner = Pattern.compile("\\\\U([0-9A-Fa-f]{8})").matcher(inner).replaceAll(m -> {
                int code = (int) Long.parseLong(m.group(1), 16);
                return Character.isValidCodePoint(code) ? Matcher.quoteReplacement(Character.toString(code)) : "";
            });
            try {
                return (String) Json.parse("\"" + inner + "\"");
            } catch (JsonException e) {
                return inner;
            }
        }
        return s;
    }

    private static String cut(String s, char at) {
        int index = s.indexOf(at);
        return index < 0 ? s : s.substring(0, index);
    }

    private static String after(String s, char at) {
        int index = s.indexOf(at);
        return index < 0 ? null : s.substring(index + 1);
    }

    private static String emptyToNull(String s) {
        return s.isEmpty() ? null : s;
    }
}
