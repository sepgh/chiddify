package io.github.sepgh.chiddify.store;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.model.Rule;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The user's settings file: lines of {@code name = value}, with # for comments.
 *
 * @param bypassLan whether private networks stay direct
 * @param rules from the rules file, which {@link Rules} reads
 */
public record Settings(int port, boolean allowLan, String remoteDns, String directDns, String testUrl, String logLevel,
        boolean bypassLan, List<Rule> rules) {
    public static final List<String> LEVELS = List.of("debug", "info", "warn", "error");

    public static final Settings DEFAULT =
            new Settings(2080, false, "1.1.1.1", "system", "https://www.gstatic.com/generate_204", "warn");

    public Settings(int port, boolean allowLan, String remoteDns, String directDns, String testUrl, String logLevel) {
        this(port, allowLan, remoteDns, directDns, testUrl, logLevel, true, List.of());
    }

    /** The settings by the names they have in the file. */
    public Map<String, String> values() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("port", String.valueOf(port));
        values.put("allow_lan", allowLan ? "yes" : "no");
        values.put("bypass_lan", bypassLan ? "yes" : "no");
        values.put("remote_dns", remoteDns);
        values.put("direct_dns", directDns);
        values.put("test_url", testUrl);
        values.put("log_level", logLevel);
        return values;
    }

    public Settings withRules(List<Rule> value) {
        return new Settings(port, allowLan, remoteDns, directDns, testUrl, logLevel, bypassLan, value);
    }

    /** Changes one line of the file, and keeps the others and the comments. */
    public static void write(Path file, String name, String value) {
        try {
            DEFAULT.with(name, value);
        } catch (IllegalArgumentException e) {
            throw new Failure(e.getMessage());
        }
        // Never write into a file that could not be read as a whole.
        read(file);
        try {
            List<String> lines = new ArrayList<>(Files.exists(file) ? Files.readAllLines(file) : List.of());
            String line = name + " = " + value;
            boolean found = false;
            for (int i = 0; i < lines.size(); i++) {
                if (lines.get(i).strip().matches(name + "\\s*=.*")) {
                    lines.set(i, line);
                    found = true;
                }
            }
            if (!found) {
                lines.add(line);
            }
            SafeFiles.writeOwn(file, String.join("\n", lines) + "\n");
        } catch (IOException e) {
            throw new Failure("cannot write " + file + ": " + e.getMessage());
        }
    }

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
            case "port" -> new Settings(port(value), allowLan, remoteDns, directDns, testUrl, logLevel, bypassLan, rules);
            case "allow_lan" -> new Settings(port, yes(value), remoteDns, directDns, testUrl, logLevel, bypassLan, rules);
            case "bypass_lan" -> new Settings(port, allowLan, remoteDns, directDns, testUrl, logLevel, yes(value), rules);
            case "remote_dns" -> new Settings(port, allowLan, address(value), directDns, testUrl, logLevel, bypassLan, rules);
            case "direct_dns" -> new Settings(port, allowLan, remoteDns, value.equals("system") ? value : address(value),
                    testUrl, logLevel, bypassLan, rules);
            case "test_url" -> new Settings(port, allowLan, remoteDns, directDns, web(value), logLevel, bypassLan, rules);
            case "log_level" -> {
                if (!LEVELS.contains(value)) {
                    throw new IllegalArgumentException("log_level must be one of " + String.join(", ", LEVELS));
                }
                yield new Settings(port, allowLan, remoteDns, directDns, testUrl, value, bypassLan, rules);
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
