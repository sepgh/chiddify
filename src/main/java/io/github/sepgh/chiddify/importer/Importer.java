package io.github.sepgh.chiddify.importer;

import io.github.sepgh.chiddify.Text;
import io.github.sepgh.chiddify.importer.Input.Entries;
import io.github.sepgh.chiddify.importer.Input.Entry;
import io.github.sepgh.chiddify.importer.Input.Format;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.model.Rejected;
import io.github.sepgh.chiddify.model.Server;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Turns entries into servers with the core's help, and explains every entry that was left out.
 *
 * <p>Entries go to the core under the names c0, c1 and so on, because the core changes some names, drops
 * others and says nothing about what it skipped. The real names are put back afterwards.
 */
public final class Importer {
    /** The core adds a number to the names it reads from links. */
    private static final Pattern MARKER = Pattern.compile("^c(\\d+)(?: § \\d+)?$");
    /** Finding one unreadable entry takes a few runs of the core. This stops a list that is nothing but broken. */
    private static final int MOST_RUNS = 600;

    private final CoreParser parser;

    public Importer(CoreParser parser) {
        this.parser = parser;
    }

    private record Found(String tag, boolean endpoint, Map<String, Object> outbound) {}

    private final class Run {
        final Format format;
        final List<Entry> entries;
        final Map<String, String> markers = new HashMap<>();
        final Map<String, Found> found = new LinkedHashMap<>();
        final Map<Integer, String> reasons = new TreeMap<>();
        int runs;

        Run(Entries input) {
            format = input.format();
            entries = input.entries();
            for (int i = 0; i < entries.size(); i++) {
                markers.putIfAbsent(entries.get(i).name(), "c" + i);
                if (webAddress(entries.get(i))) {
                    // The core would download it, which is not its business.
                    reasons.put(i, "a web address inside a list; add it by itself if it is a subscription");
                }
                if (format == Format.SING_BOX) {
                    // Before any core sees it: some types run a program as soon as they are created.
                    for (Object outbound : Json.asMap(entries.get(i).content()).values()) {
                        String problem = Guard.problem(Json.asMap(outbound));
                        if (problem != null) {
                            reasons.put(i, problem);
                        }
                    }
                }
            }
            // The markers are complete only now.
            for (int i = 0; i < entries.size() && format == Format.SING_BOX; i++) {
                for (Object outbound : Json.asMap(entries.get(i).content()).values()) {
                    String detour = Json.string(Json.asMap(outbound), "detour", "");
                    if (!detour.isEmpty() && !markers.containsKey(detour)) {
                        reasons.putIfAbsent(i, "it connects through \"" + Text.name(detour) + "\", which is not a server");
                    }
                }
            }
        }

        /** Reads entries from..to together; if the core refuses them, halves them until the culprit is alone. */
        void read(int from, int to) {
            if (++runs > MOST_RUNS) {
                for (int i = from; i < to; i++) {
                    reasons.putIfAbsent(i, "not tried: too many other entries were broken");
                }
                return;
            }
            String text = text(from, to);
            if (text.isEmpty()) {
                return;
            }
            try {
                Map<String, Object> config = parser.parse(text);
                Json.maps(config, "outbounds").forEach(o -> add(o, false));
                Json.maps(config, "endpoints").forEach(o -> add(o, true));
            } catch (CoreParser.Refused e) {
                if (to - from == 1) {
                    reasons.putIfAbsent(from, withoutSecrets(e.getMessage(), entries.get(from)));
                    return;
                }
                int middle = (from + to) >>> 1;
                read(from, middle);
                read(middle, to);
            }
        }

        private void add(Map<String, Object> outbound, boolean endpoint) {
            if (InputReader.isServerType(Json.string(outbound, "type", ""))) {
                Map<String, Object> content = new LinkedHashMap<>(outbound);
                String tag = String.valueOf(content.remove("tag"));
                String problem = Guard.problem(content);
                if (problem != null) {
                    int entry = entries.size() == 1 ? 0 : entry(tag);
                    if (entry >= 0) {
                        reasons.putIfAbsent(entry, problem);
                    }
                    return;
                }
                Guard.clean(content);
                found.putIfAbsent(tag, new Found(tag, endpoint, content));
            }
        }

        private String text(int from, int to) {
            StringBuilder text = new StringBuilder();
            Map<String, Object> config = new LinkedHashMap<>();
            List<Object> configs = new ArrayList<>();
            for (int i = from; i < to; i++) {
                if (reasons.containsKey(i)) {
                    continue;
                }
                Object content = entries.get(i).content();
                String marker = "c" + i;
                switch (format) {
                    case LINKS -> text.append(InputReader.rename((String) content, marker)).append('\n');
                    case CLASH -> text.append(InputReader.renameClash((String) content, marker));
                    case SING_BOX -> Json.asMap(content).forEach((key, value) -> {
                        Map<String, Object> outbound = new LinkedHashMap<>(Json.asMap(value));
                        outbound.put("tag", marker);
                        if (outbound.get("detour") instanceof String detour) {
                            outbound.put("detour", markers.get(detour));
                        }
                        Json.asList(config.computeIfAbsent(key, k -> new ArrayList<>())).add(outbound);
                    });
                    case XRAY -> {
                        Map<String, Object> one = new LinkedHashMap<>(Json.asMap(content));
                        one.put("remarks", marker);
                        configs.add(one);
                    }
                    case OPAQUE -> text.append(content);
                }
            }
            return switch (format) {
                case LINKS, OPAQUE -> text.toString();
                case CLASH -> text.isEmpty() ? "" : "proxies:\n" + text;
                case SING_BOX -> config.isEmpty() ? "" : Json.write(config);
                case XRAY -> configs.isEmpty() ? "" : Json.write(configs);
            };
        }

        /** The entry a result came from, or -1 when the core made it up or named it itself. */
        int entry(String tag) {
            Matcher marker = MARKER.matcher(tag);
            if (marker.matches() && marker.group(1).length() < 9) {
                int index = Integer.parseInt(marker.group(1));
                return index < entries.size() && format != Format.OPAQUE ? index : -1;
            }
            return -1;
        }
    }

    /**
     * @param owner id of the profile the servers will belong to
     * @param fromProvider true for a subscription, where some "servers" are only messages
     */
    public ImportResult read(Entries input, String owner, boolean fromProvider) {
        Run run = new Run(input);
        run.read(0, input.entries().size());
        Map<String, String> invalid = run.found.isEmpty() ? Map.of()
                : parser.invalid(tagged(run, false), tagged(run, true));

        Set<Object> detours = run.found.values().stream().map(f -> f.outbound().get("detour")).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<String, Server> servers = new LinkedHashMap<>();
        boolean[] seen = new boolean[run.entries.size()];
        for (Found f : run.found.values()) {
            int entry = run.entry(f.tag());
            String name = entry >= 0 ? run.entries.get(entry).name()
                    : run.format == Format.OPAQUE && run.found.size() == 1 && !run.entries.getFirst().name().isEmpty()
                            ? run.entries.getFirst().name() : f.tag();
            if (entry >= 0) {
                seen[entry] = true;
            }
            boolean helper = entry < 0 && detours.contains(f.tag());
            Server server = server(f, name, owner, run.found, helper);
            String problem = invalid.get(f.tag());
            if (problem != null && entry >= 0) {
                problem = withoutSecrets(problem, run.entries.get(entry));
            }
            if (problem == null && !helper) {
                problem = ServerCheck.problem(server, fromProvider);
            }
            if (problem == null) {
                servers.putIfAbsent(server.id(), server);
            } else if (entry >= 0) {
                run.reasons.put(entry, problem);
            }
        }
        for (int i = 0; i < seen.length; i++) {
            if (!seen[i] && !(run.format == Format.OPAQUE && !servers.isEmpty())) {
                run.reasons.putIfAbsent(i, "not understood by the core");
            }
        }
        List<Rejected> rejected = new ArrayList<>();
        run.reasons.forEach((i, why) -> rejected.add(new Rejected(run.entries.get(i).label(), why)));
        // A server cannot work through one that was left out, nor through one that is left out for this reason.
        List<Server> cut;
        do {
            cut = servers.values().stream().filter(s -> s.detour() != null && !servers.containsKey(s.detour())).toList();
            for (Server s : cut) {
                servers.remove(s.id());
                rejected.add(new Rejected(s.type() + " \"" + s.name() + "\"", "it connects through a server that was left out"));
            }
        } while (!cut.isEmpty());
        return new ImportResult(List.copyOf(servers.values()), List.copyOf(rejected));
    }

    private static List<Object> tagged(Run run, boolean endpoints) {
        List<Object> tagged = new ArrayList<>();
        for (Found f : run.found.values()) {
            if (f.endpoint() == endpoints) {
                Map<String, Object> outbound = new LinkedHashMap<>();
                outbound.put("tag", f.tag());
                outbound.putAll(f.outbound());
                if (outbound.get("detour") instanceof String detour && !run.found.containsKey(detour)) {
                    outbound.remove("detour");
                }
                tagged.add(outbound);
            }
        }
        return tagged;
    }

    private static boolean webAddress(Entry entry) {
        return entry.content() instanceof String s && s.matches("(?i)^https?://.*");
    }

    private static Server server(Found f, String name, String owner, Map<String, Found> all, boolean helper) {
        Map<String, Object> outbound = new LinkedHashMap<>(f.outbound());
        String detour = null;
        if (outbound.remove("detour") instanceof String tag && all.containsKey(tag) && !tag.equals(f.tag())) {
            detour = id(owner, all.get(tag), all, 0);
        }
        String shown = Text.name(name);
        Server server = new Server(id(owner, f, all, 0), shown, f.endpoint(), outbound, detour, helper, false);
        if (shown.isEmpty()) {
            String address = Text.name(server.host() + ":" + server.port());
            return new Server(server.id(), address, f.endpoint(), outbound, detour, helper, false);
        }
        return server;
    }

    /** The same server in the same profile always gets the same id, whatever it is called. */
    private static String id(String owner, Found f, Map<String, Found> all, int depth) {
        Map<String, Object> outbound = new LinkedHashMap<>(f.outbound());
        String through = "";
        if (outbound.remove("detour") instanceof String tag && all.containsKey(tag) && depth < 8) {
            through = id(owner, all.get(tag), all, depth + 1);
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((owner + "\n" + through + "\n" + Json.write(outbound)).getBytes(StandardCharsets.UTF_8));
            return "s" + HexFormat.of().formatHex(Arrays.copyOf(hash, 8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The core may quote a part of what it refused. A user ID, password or key does not belong in a message. */
    private static String withoutSecrets(String reason, Entry entry) {
        String clean = reason;
        Object content = entry.content();
        String text = content instanceof String s ? s : Json.write(content);
        for (String word : reason.split("[\\s\"'\\[\\],=]+")) {
            boolean plainWord = word.matches("[a-z]{1,20}:?|[a-z0-9]+(-[a-z0-9]+){1,4}") && !word.matches(".*\\d.*\\d.*\\d.*");
            if (word.length() >= 6 && !plainWord && text.contains(word)) {
                clean = clean.replace(word, "...");
            }
        }
        return clean;
    }
}
