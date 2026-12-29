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
 * @param ipv6 whether programs hear of IPv6 addresses in TUN mode
 * @param atBoot whether the system service connects when the computer starts
 * @param autoUpdate whether subscriptions are updated in the background
 * @param checkUpdates whether chiddify looks for its own new versions in the background
 * @param fragment how the start of a TLS connection to a server is split, one of {@link #FRAGMENTS}
 * @param plainIcons whether the interface only uses ASCII
 * @param rules from the rules file, which {@link Rules} reads
 */
public record Settings(int port, boolean allowLan, String remoteDns, String directDns, String testUrl, String logLevel,
        boolean bypassLan, boolean ipv6, boolean atBoot, boolean autoUpdate, boolean checkUpdates, String fragment,
        boolean plainIcons, List<Rule> rules) {
    public static final List<String> FRAGMENTS = List.of("off", "records", "packets");
    public static final List<String> LEVELS = List.of("debug", "info", "warn", "error");

    public static final Settings DEFAULT =
            new Settings(2080, false, "1.1.1.1", "system", "https://www.gstatic.com/generate_204", "warn");

    public Settings(int port, boolean allowLan, String remoteDns, String directDns, String testUrl, String logLevel) {
        this(port, allowLan, remoteDns, directDns, testUrl, logLevel, true, List.of());
    }

    public Settings(int port, boolean allowLan, String remoteDns, String directDns, String testUrl, String logLevel,
            boolean bypassLan, List<Rule> rules) {
        this(port, allowLan, remoteDns, directDns, testUrl, logLevel, bypassLan, false, false, true, true, "off", false, rules);
    }

    /** The settings by the names they have in the file. */
    public Map<String, String> values() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("port", String.valueOf(port));
        values.put("allow_lan", allowLan ? "yes" : "no");
        values.put("bypass_lan", bypassLan ? "yes" : "no");
        values.put("ipv6", ipv6 ? "yes" : "no");
        values.put("at_boot", atBoot ? "yes" : "no");
        values.put("auto_update", autoUpdate ? "yes" : "no");
        values.put("check_updates", checkUpdates ? "yes" : "no");
        values.put("fragment", fragment);
        values.put("plain_icons", plainIcons ? "yes" : "no");
        values.put("remote_dns", remoteDns);
        values.put("direct_dns", directDns);
        values.put("test_url", testUrl);
        values.put("log_level", logLevel);
        return values;
    }

    public Settings withRules(List<Rule> value) {
        return new Settings(port, allowLan, remoteDns, directDns, testUrl, logLevel, bypassLan, ipv6, atBoot,
                autoUpdate, checkUpdates, fragment, plainIcons, value);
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
        Map<String, String> all = values();
        if (all.replace(name, value) == null) {
            throw new IllegalArgumentException("unknown setting \"" + name + "\"");
        }
        return new Settings(port(all.get("port")), yes(all.get("allow_lan")), address(all.get("remote_dns")),
                all.get("direct_dns").equals("system") ? "system" : address(all.get("direct_dns")), web(all.get("test_url")),
                level(all.get("log_level")), yes(all.get("bypass_lan")), yes(all.get("ipv6")), yes(all.get("at_boot")),
                yes(all.get("auto_update")), yes(all.get("check_updates")), fragment(all.get("fragment")),
                yes(all.get("plain_icons")), rules);
    }

    private static String fragment(String value) {
        if (!FRAGMENTS.contains(value)) {
            throw new IllegalArgumentException("fragment must be one of " + String.join(", ", FRAGMENTS));
        }
        return value;
    }

    private static String level(String value) {
        if (!LEVELS.contains(value)) {
            throw new IllegalArgumentException("log_level must be one of " + String.join(", ", LEVELS));
        }
        return value;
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
        if (Dns.named(value).isPresent()) {
            return value;
        }
        if (value.matches("[0-9.]{7,15}") || value.matches("[0-9a-fA-F:]*:[0-9a-fA-F:.]*")) {
            return value;
        }
        throw new IllegalArgumentException("expected an IP address, or one of "
                + String.join(", ", Dns.ALL.stream().map(Dns::id).toList()));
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
