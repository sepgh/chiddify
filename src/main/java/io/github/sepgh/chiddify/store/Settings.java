package io.github.sepgh.chiddify.store;

import io.github.sepgh.chiddify.Failure;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** The user's settings file: lines of {@code name = value}, with # for comments. */
public record Settings(int port, boolean allowLan, String remoteDns, String directDns, String testUrl, String logLevel) {
    private static final List<String> LEVELS = List.of("debug", "info", "warn", "error");

    public static final Settings DEFAULT =
            new Settings(2080, false, "1.1.1.1", "system", "https://www.gstatic.com/generate_204", "warn");

    public static Settings read(Path file) {
        Settings settings = DEFAULT;
        List<String> lines;
        try {
            if (!Files.exists(file)) {
                return settings;
            }
            lines = Files.readAllLines(file);
        } catch (IOException e) {
            throw new Failure("cannot read " + file + ": " + e.getMessage());
        }
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            int equals = line.indexOf('=');
            try {
                if (equals < 0) {
                    throw new IllegalArgumentException("expected name = value");
                }
                settings = settings.with(line.substring(0, equals).strip(), line.substring(equals + 1).strip());
            } catch (IllegalArgumentException e) {
                throw new Failure(file + ", line " + (i + 1) + ": " + e.getMessage());
            }
        }
        return settings;
    }

    private Settings with(String name, String value) {
        return switch (name) {
            case "port" -> new Settings(port(value), allowLan, remoteDns, directDns, testUrl, logLevel);
            case "allow_lan" -> new Settings(port, yes(value), remoteDns, directDns, testUrl, logLevel);
            case "remote_dns" -> new Settings(port, allowLan, address(value), directDns, testUrl, logLevel);
            case "direct_dns" -> new Settings(port, allowLan, remoteDns, value.equals("system") ? value : address(value),
                    testUrl, logLevel);
            case "test_url" -> new Settings(port, allowLan, remoteDns, directDns, web(value), logLevel);
            case "log_level" -> {
                if (!LEVELS.contains(value)) {
                    throw new IllegalArgumentException("log_level must be one of " + String.join(", ", LEVELS));
                }
                yield new Settings(port, allowLan, remoteDns, directDns, testUrl, value);
            }
            default -> throw new IllegalArgumentException("unknown setting \"" + name + "\"");
        };
    }

    private static int port(String value) {
        if (value.matches("\\d{1,5}")) {
            int port = Integer.parseInt(value);
            if (port >= 1024 && port <= 65535) {
                return port;
            }
        }
        throw new IllegalArgumentException("port must be a number from 1024 to 65535");
    }

    private static boolean yes(String value) {
        return switch (value) {
            case "yes", "true", "on" -> true;
            case "no", "false", "off" -> false;
            default -> throw new IllegalArgumentException("expected yes or no");
        };
    }

    private static String address(String value) {
        if (value.matches("[0-9.]{7,15}") || value.matches("[0-9a-fA-F:]*:[0-9a-fA-F:.]*")) {
            return value;
        }
        throw new IllegalArgumentException("expected an IP address");
    }

    /** The core quietly tests with an address of its own when this one is not https. */
    private static String web(String value) {
        URI uri = URI.create(value);
        if (uri.getHost() == null || !"https".equals(uri.getScheme())) {
            throw new IllegalArgumentException("test_url must start with https://");
        }
        return value;
    }
}
