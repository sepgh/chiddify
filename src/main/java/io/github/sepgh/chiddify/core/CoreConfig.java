package io.github.sepgh.chiddify.core;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.model.Rule;
import io.github.sepgh.chiddify.model.Server;
import io.github.sepgh.chiddify.model.State;
import io.github.sepgh.chiddify.store.Dns;
import io.github.sepgh.chiddify.store.Lists;
import io.github.sepgh.chiddify.store.Settings;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Writes the core's configuration. */
public final class CoreConfig {
    /** The group that the user switches. */
    static final String SELECT = "select";
    /** The network interface of TUN mode. */
    public static final String TUN = "chiddify0";

    private CoreConfig() {}

    /**
     * @param cache where the core remembers its choices, or null for a core that only tests
     * @param tun whether the core takes the traffic of every program
     * @param lists where the ready-made lists are, or null when no rule counts, as in a test
     */
    public static Map<String, Object> build(State state, Settings settings, Endpoint api, Path cache, boolean tun, Lists lists) {
        List<Server> servers = state.active();
        List<String> choices = servers.stream().filter(s -> !s.helper()).map(Server::id).toList();
        if (choices.isEmpty()) {
            throw new Failure("there are no servers yet; add some with: chiddify add LINK");
        }
        List<String> selectable = new ArrayList<>(List.of(State.AUTO));
        selectable.addAll(choices);

        List<Object> outbounds = new ArrayList<>();
        outbounds.add(Json.object("type", "selector", "tag", SELECT, "outbounds", selectable, "default", state.selected(),
                "interrupt_exist_connections", true));
        outbounds.add(Json.object("type", "urltest", "tag", State.AUTO, "outbounds", choices, "url", settings.testUrl()));
        // The core tests every outbound, this one too, and after a test that worked it asks public sites for the
        // address it has there. Here that would be the user's own. So this outbound cannot find any site by name:
        // the core's requests fail, and the rules resolve names before traffic gets here.
        outbounds.add(Json.object("type", "direct", "tag", "direct", "domain_resolver", "no-names"));
        List<Object> endpoints = new ArrayList<>();
        for (Server server : servers) {
            Map<String, Object> outbound = Json.object("tag", server.id());
            outbound.putAll(split(server.outbound(), settings.fragment()));
            if (server.detour() != null) {
                outbound.put("detour", server.detour());
            }
            (server.endpoint() ? endpoints : outbounds).add(outbound);
        }

        List<Object> inbounds = new ArrayList<>();
        if (cache != null) {
            inbounds.add(Json.object("type", "mixed", "tag", "proxy", "listen",
                    settings.allowLan() ? "0.0.0.0" : "127.0.0.1", "listen_port", (long) settings.port()));
        }

        if (tun) {
            // Without an IPv6 address here, IPv6 traffic would go around the server.
            List<String> addresses = ipv6() ? List.of("172.19.0.1/30", "fdfe:dcba:9876::1/126") : List.of("172.19.0.1/30");
            inbounds.add(Json.object("type", "tun", "tag", "tun", "interface_name", TUN, "address", addresses, "mtu", 1500L,
                    "auto_route", true, "strict_route", true));
        }

        Map<String, Object> direct = settings.directDns().equals("system")
                ? Json.object("type", "local", "tag", "direct-dns")
                : Json.object("type", "udp", "tag", "direct-dns", "server", Dns.address(settings.directDns()));
        Map<String, Object> dns = Json.object("servers", List.of(direct,
                remoteDns(settings.remoteDns()),
                Json.object("type", "hosts", "tag", "no-names", "path", List.of("/dev/null"))),
                "rules", dnsRules(settings, lists == null ? List.of() : settings.rules(), tun), "final", "remote-dns");

        List<Object> rules = new ArrayList<>(List.of(
                Json.object("action", "sniff"),
                Json.object("protocol", "dns", "action", "hijack-dns"),
                Json.object("clash_mode", "Direct", "action", "resolve", "server", "direct-dns"),
                Json.object("clash_mode", "Direct", "outbound", "direct"),
                Json.object("clash_mode", "Global", "outbound", SELECT)));
        List<Rule> own = lists == null ? List.of() : settings.rules().stream().filter(Rule::on).toList();
        own.forEach(rule -> rules.addAll(route(rule)));
        if (settings.bypassLan()) {
            rules.add(Json.object("ip_is_private", true, "outbound", "direct"));
        }

        Map<String, Object> experimental = Json.object(
                "clash_api", Json.object("external_controller", "127.0.0.1:" + api.port(), "secret", api.secret(),
                        "default_mode", apiMode(state.mode())),
                "monitoring", Json.object("urls", List.of(settings.testUrl())));
        if (cache != null) {
            experimental.put("cache_file", Json.object("enabled", true, "path", cache.toString()));
        }
        Map<String, Object> config = Json.object("log", Json.object("level", settings.logLevel()), "dns", dns,
                "inbounds", inbounds);
        if (!endpoints.isEmpty()) {
            config.put("endpoints", endpoints);
        }
        config.put("outbounds", outbounds);
        Map<String, Object> route = Json.object("rules", rules, "final", SELECT, "auto_detect_interface", true,
                "default_domain_resolver", "direct-dns");
        Set<String> needed = Lists.needed(own);
        if (!needed.isEmpty()) {
            route.put("rule_set", needed.stream().map(name -> Json.object("type", "local", "tag", name, "format", "binary",
                    "path", lists.file(name).toString())).toList());
        }
        config.put("route", route);
        config.put("experimental", experimental);
        return config;
    }

    /** Encrypted when the provider is known, so that whoever runs the server cannot read or change the answers. */
    private static Map<String, Object> remoteDns(String value) {
        return Dns.named(value).map(dns -> Json.object("type", "https", "tag", "remote-dns", "server", dns.address(),
                        "tls", Json.object("enabled", true, "server_name", dns.host()), "detour", SELECT))
                .orElseGet(() -> Json.object("type", "tcp", "tag", "remote-dns", "server", value, "detour", SELECT));
    }

    /** The names of sites that are reached directly are looked up directly too. */
    private static List<Object> dnsRules(Settings settings, List<Rule> own, boolean tun) {
        List<Object> result = new ArrayList<>();
        if (tun && !settings.ipv6()) {
            // Programs prefer IPv6, and wait a long time when the server has none. So they never hear of it.
            result.add(Json.object("inbound", List.of("tun"), "query_type", List.of("AAAA"), "action", "predefined"));
        }
        result.addAll(List.of(Json.object("clash_mode", "Direct", "server", "direct-dns"),
                Json.object("clash_mode", "Global", "server", "remote-dns")));
        own.stream().filter(Rule::on).forEach(r -> {
            // An address or a list of them says nothing about a name.
            List<Map<String, Object>> names = r.listed() ? names(r)
                    : List.of("domain", "suffix", "keyword").contains(r.kind()) ? List.of(match(r)) : List.of();
            names.forEach(rule -> {
                rule.put("server", r.action().equals("direct") ? "direct-dns" : "remote-dns");
                result.add(rule);
            });
        });
        return result;
    }

    /** Whether this computer can give a new network interface an IPv6 address. */
    private static boolean ipv6() {
        try {
            return Files.readString(Path.of("/proc/sys/net/ipv6/conf/default/disable_ipv6")).strip().equals("0");
        } catch (IOException e) {
            return false;
        }
    }

    /** Splits the start of a TLS connection, where a network looks for the site's name. */
    private static Map<String, Object> split(Map<String, Object> outbound, String fragment) {
        Map<String, Object> tls = Json.asMap(outbound.get("tls"));
        // The others run over UDP, or have no TLS of their own.
        if (fragment.equals("off") || tls == null || !Json.bool(tls, "enabled", false)
                || !List.of("vless", "vmess", "trojan", "anytls", "http").contains(Json.string(outbound, "type", ""))
                || List.of("fragment", "record_fragment", "tls_fragment").stream().anyMatch(tls::containsKey)) {
            return outbound;
        }
        Map<String, Object> changed = new LinkedHashMap<>(tls);
        changed.put(fragment.equals("records") ? "record_fragment" : "fragment", true);
        Map<String, Object> result = new LinkedHashMap<>(outbound);
        result.put("tls", changed);
        return result;
    }

    private static List<Object> route(Rule rule) {
        if (!rule.listed()) {
            return route(rule, match(rule));
        }
        List<Object> result = new ArrayList<>();
        names(rule).forEach(match -> result.addAll(route(rule, match)));
        List<String> addresses = Lists.addresses(rule);
        if (!addresses.isEmpty()) {
            result.addAll(route(rule, Json.object("rule_set", addresses)));
        }
        return result;
    }

    /** What a ready-made list knows by name. Each part counts alone, also while the other one is still empty. */
    private static List<Map<String, Object>> names(Rule rule) {
        List<Map<String, Object>> all = new ArrayList<>();
        if (rule.kind().equals("country")) {
            all.add(Json.object("domain_suffix", rule.endings()));
        }
        if (!Lists.sites(rule).isEmpty()) {
            all.add(Json.object("rule_set", Lists.sites(rule)));
        }
        return all;
    }

    private static List<Object> route(Rule rule, Map<String, Object> match) {
        Map<String, Object> last = new LinkedHashMap<>(match);
        switch (rule.action()) {
            case "proxy" -> last.put("outbound", SELECT);
            case "block" -> last.put("action", "reject");
            default -> {
                last.put("outbound", "direct");
                Map<String, Object> resolve = new LinkedHashMap<>(match);
                resolve.put("action", "resolve");
                resolve.put("server", "direct-dns");
                return List.of(resolve, last);
            }
        }
        return List.of(last);
    }

    private static Map<String, Object> match(Rule rule) {
        String value = rule.value();
        return switch (rule.kind()) {
            case "domain" -> Json.object("domain", List.of(value));
            case "suffix" -> Json.object("domain_suffix", List.of("." + value), "domain", List.of(value));
            case "keyword" -> Json.object("domain_keyword", List.of(value));
            case "ip" -> Json.object("ip_cidr", List.of(value));
            case "port" -> value.contains("-") ? Json.object("port_range", List.of(value.replace('-', ':')))
                    : Json.object("port", List.of(Long.valueOf(value)));
            default -> Json.object(value.startsWith("/") ? "process_path" : "process_name", List.of(value));
        };
    }

    /** The API writes modes as Rule, Global and Direct. */
    static String apiMode(String mode) {
        return Character.toUpperCase(mode.charAt(0)) + mode.substring(1);
    }
}
