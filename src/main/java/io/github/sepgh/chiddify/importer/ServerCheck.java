package io.github.sepgh.chiddify.importer;

import io.github.sepgh.chiddify.Text;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.model.Server;

/** The core accepts servers that can never work. This finds them. */
final class ServerCheck {
    private ServerCheck() {}

    /** Why the server cannot work, or null. */
    static String problem(Server server, boolean fromProvider) {
        String host = server.host();
        // These carry no server of their own, or name it elsewhere.
        boolean addressed = server.outbound().containsKey("server") || server.outbound().containsKey("server_port");
        if (addressed) {
            if (!host.equals(Text.clean(host)) || host.contains(" ")) {
                return "its address has characters that no address has";
            }
            if (host.isBlank()) {
                return "the address is missing";
            }
            if (server.port() < 1 || server.port() > 65535) {
                return "the port is missing or wrong";
            }
            boolean nowhere = host.equals("0.0.0.0") || server.port() == 1;
            if (nowhere || (fromProvider && (host.equals("127.0.0.1") || host.equals("localhost")))) {
                return "a message from the provider, not a server";
            }
        }
        String needed = switch (server.type()) {
            case "vless", "vmess" -> "uuid";
            case "trojan", "shadowsocks", "hysteria2", "anytls" -> "password";
            default -> null;
        };
        if (needed != null && Json.string(server.outbound(), needed, "").isEmpty()) {
            return needed.equals("uuid") ? "the user ID is missing" : "the password is missing";
        }
        return null;
    }
}
