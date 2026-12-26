package io.github.sepgh.chiddify.importer;

import io.github.sepgh.chiddify.Text;
import io.github.sepgh.chiddify.json.Json;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Decides which server descriptions the core may get. They come from strangers, and some of the core's
 * options run programs, read and write files, or open the user's network. So this lists what is allowed;
 * whatever the core learns in the future stays out until someone adds it here.
 */
final class Guard {
    private static final Set<String> TYPES = Set.of("vless", "vmess", "trojan", "shadowsocks", "shadowsocksr", "shadowtls",
            "hysteria", "hysteria2", "tuic", "juicity", "anytls", "naive", "mieru", "snell", "shadowquic", "sudoku",
            "trusttunnel", "socks", "http", "ssh", "wireguard", "awg", "warp");
    private static final Set<String> TRANSPORTS =
            Set.of("", "tcp", "raw", "http", "ws", "grpc", "httpupgrade", "quic", "xhttp", "splithttp", "kcp", "mkcp");
    private static final Set<String> PLUGINS = Set.of("", "obfs-local", "v2ray-plugin");

    private static final Set<String> ALLOWED = Set.of("type", "detour", "server", "server_port", "server_ports", "hop_interval",
            "hop_interval_max", "uuid", "username", "user", "password", "method", "security", "flow", "encryption",
            "alter_id", "global_padding", "authenticated_length", "packet_encoding", "network", "tls", "transport",
            "multiplex", "udp_over_tcp", "udp_over_stream", "plugin", "plugin_opts", "obfs", "obfs_param", "obfs_mode",
            "obfs_host", "protocol", "protocol_param", "version", "auth", "auth_str", "up", "up_mbps", "down", "down_mbps",
            "recv_window", "recv_window_conn", "disable_mtu_discovery", "bbr_profile", "disable_chrome_parrot",
            "congestion_control", "udp_relay_mode", "zero_rtt_handshake", "heartbeat", "pinned_certchain_sha256",
            "underlay", "idle_session_check_interval", "idle_session_timeout", "min_idle_session", "client_metadata",
            "idle_timeout", "keep_alive_period", "stream_receive_window", "connection_receive_window",
            "max_concurrent_streams", "initial_packet_size", "disable_path_mtu_discovery", "insecure_concurrency",
            "extra_headers", "connection_rotation_interval", "quic", "quic_congestion_control",
            "quic_session_receive_window", "portBindings", "multiplexing", "handshake_mode", "tcp_fragment", "psk",
            "userkey", "reuse", "mode", "server_name", "alpn", "health_check", "key", "aead_method", "padding_min",
            "padding_max", "table_type", "enable_pure_downlink", "custom_table", "custom_tables", "http_mask", "path",
            "headers", "disable_version_fallback", "private_key", "private_key_passphrase", "host_key",
            "host_key_algorithms", "client_version", "cipher", "mac", "kex_algorithm", "address", "local_address", "mtu",
            "peers", "peer_public_key", "pre_shared_key", "reserved", "noise", "awg", "mtu_discovery", "fallback_address",
            "profile", "unique_identifier", "masque", "persistent_keepalive_interval", "finalmask", "tls_fragment",
            "connect_timeout", "tcp_fast_open", "tcp_multi_path", "udp_fragment", "disable_tcp_keep_alive",
            "tcp_keep_alive", "tcp_keep_alive_interval");

    /** Settings for the provider's idea of the user's computer. Servers work without them. */
    private static final Set<String> IGNORED = Set.of("tag", "bind_interface", "inet4_bind_address", "inet6_bind_address",
            "bind_address_no_port", "protect_path", "routing_mark", "reuse_addr", "netns", "domain_resolver",
            "domain_strategy", "network_strategy", "network_type", "fallback_network_type", "fallback_delay", "system",
            "system_interface", "gso", "name", "interface_name", "listen_port", "workers", "udp_timeout", "udp_mapping",
            "udp_filtering", "udp_nat_max", "on_demand", "lazy", "useIntegratedTun", "scanner", "brutal_debug");

    /** At any depth: names of files and programs. A web server's "path" is neither. */
    private static final Pattern FILES =
            Pattern.compile("(?i).+_path|.*(file|filename|directory|folder|executable|command|program|wrapper|script)");

    private Guard() {}

    /** Why chiddify does not pass this server on, or null. */
    static String problem(Map<String, Object> server) {
        String type = Json.string(server, "type", "");
        if (!TYPES.contains(type)) {
            return "servers of the type \"" + Text.name(type) + "\" are not supported";
        }
        for (Map.Entry<String, Object> option : server.entrySet()) {
            if (IGNORED.contains(option.getKey())) {
                continue;
            }
            if (!ALLOWED.contains(option.getKey())) {
                return refused(option.getKey());
            }
            String inside = fileOption(option.getValue());
            if (inside != null) {
                return refused(inside);
            }
        }
        Map<String, Object> transport = Json.asMap(server.get("transport"));
        if (transport != null && !TRANSPORTS.contains(Json.string(transport, "type", ""))) {
            return refused("transport " + Json.string(transport, "type", ""));
        }
        if (!PLUGINS.contains(Json.string(server, "plugin", ""))) {
            return refused("plugin " + Json.string(server, "plugin", ""));
        }
        // The plugin reads the file that "cert" names.
        if (Pattern.compile("(^|;)\\s*cert\\s*=").matcher(Json.string(server, "plugin_opts", "").replace("\\", "")).find()) {
            return refused("plugin option cert");
        }
        return null;
    }

    /** Removes the settings that the server works without. */
    static void clean(Map<String, Object> server) {
        server.keySet().removeAll(IGNORED);
    }

    private static String refused(String option) {
        return "it uses the option \"" + Text.name(option) + "\", which chiddify does not allow";
    }

    private static String fileOption(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().map(Guard::fileOption).filter(java.util.Objects::nonNull).findFirst().orElse(null);
        }
        Map<String, Object> map = Json.asMap(value);
        if (map == null) {
            return null;
        }
        for (Map.Entry<String, Object> option : map.entrySet()) {
            // Headers have any name; their values are only sent.
            if (option.getKey().equals("headers")) {
                continue;
            }
            if (FILES.matcher(option.getKey()).matches()) {
                return option.getKey();
            }
            String inside = fileOption(option.getValue());
            if (inside != null) {
                return inside;
            }
        }
        return null;
    }
}
