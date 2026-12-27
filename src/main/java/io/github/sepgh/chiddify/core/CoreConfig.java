package io.github.sepgh.chiddify.core;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.model.Rule;
import io.github.sepgh.chiddify.model.Server;
import io.github.sepgh.chiddify.model.State;
import io.github.sepgh.chiddify.store.Settings;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Writes the core's configuration. */
public final class CoreConfig {
    /** The group that the user switches. */
    static final String SELECT = "select";

    private CoreConfig() {}

    /**
     * @param cache where the core remembers its choices, or null for a core that only tests
     */
    public static Map<String, Object> build(State state, Settings settings, Endpoint api, Path cache) {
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
            outbound.putAll(server.outbound());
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

        Map<String, Object> direct = settings.directDns().equals("system")
                ? Json.object("type", "local", "tag", "direct-dns")
                : Json.object("type", "udp", "tag", "direct-dns", "server", settings.directDns());
        Map<String, Object> dns = Json.object("servers", List.of(direct,
                Json.object("type", "tcp", "tag", "remote-dns", "server", settings.remoteDns(), "detour", SELECT),
                Json.object("type", "hosts", "tag", "no-names", "path", List.of("/dev/null"))),
                "rules", dnsRules(settings.rules()), "final", "remote-dns");

        List<Object> rules = new ArrayList<>(List.of(
                Json.object("action", "sniff"),
                Json.object("protocol", "dns", "action", "hijack-dns"),
                Json.object("clash_mode", "Direct", "action", "resolve", "server", "direct-dns"),
                Json.object("clash_mode", "Direct", "outbound", "direct"),
                Json.object("clash_mode", "Global", "outbound", SELECT)));
        settings.rules().stream().filter(Rule::on).forEach(rule -> rules.addAll(route(rule)));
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
        config.put("route", Json.object("rules", rules, "final", SELECT, "auto_detect_interface", true,
                "default_domain_resolver", "direct-dns"));
        config.put("experimental", experimental);
        return config;
    }

    /** The names of sites that are reached directly are looked up directly too. */
    private static List<Object> dnsRules(List<Rule> rules) {
        List<Object> result = new ArrayList<>(List.of(Json.object("clash_mode", "Direct", "server", "direct-dns"),
                Json.object("clash_mode", "Global", "server", "remote-dns")));
        rules.stream().filter(Rule::on).filter(r -> List.of("domain", "suffix", "keyword").contains(r.kind())).forEach(r -> {
            Map<String, Object> rule = match(r);
            rule.put("server", r.action().equals("direct") ? "direct-dns" : "remote-dns");
            result.add(rule);
        });
        return result;
    }

    private static List<Object> route(Rule rule) {
        Map<String, Object> last = match(rule);
        switch (rule.action()) {
            case "proxy" -> last.put("outbound", SELECT);
            case "block" -> last.put("action", "reject");
            default -> {
                last.put("outbound", "direct");
                Map<String, Object> resolve = match(rule);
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
