package io.github.sepgh.chiddify.model;

import java.net.IDN;
import java.net.InetAddress;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Where some traffic goes: {@code direct suffix example.com}.
 *
 * @param on whether it counts now
 * @param action one of {@link #ACTIONS}
 * @param kind one of {@link #KINDS}
 */
public record Rule(boolean on, String action, String kind, String value) {
    public static final List<String> ACTIONS = List.of("proxy", "direct", "block");
    public static final List<String> KINDS = List.of("domain", "suffix", "keyword", "ip", "port", "process", "list", "country");
    /** Ready-made lists of sites and addresses. */
    public static final List<String> LISTS = List.of("ads", "malware", "phishing", "miners");
    private static final String OFF = "off ";

    /**
     * Reads {@code [off] ACTION [KIND] VALUE}. The kind can be left out for a site, an address or a port.
     *
     * @throws IllegalArgumentException with a text for the user
     */
    public static Rule parse(String line) {
        String text = line.strip();
        boolean on = !text.startsWith(OFF);
        String[] parts = (on ? text : text.substring(OFF.length()).strip()).split("\\s+", 3);
        String action = parts[0].toLowerCase(Locale.ROOT);
        if (!ACTIONS.contains(action)) {
            throw new IllegalArgumentException("a rule starts with proxy, direct or block");
        }
        if (parts.length == 1) {
            throw new IllegalArgumentException("say what to " + action + ", such as: " + action + " example.com");
        }
        String kind = parts[1].toLowerCase(Locale.ROOT);
        if (KINDS.contains(kind)) {
            if (parts.length == 2) {
                throw new IllegalArgumentException("the " + kind + " is missing");
            }
            return new Rule(on, action, kind, checked(kind, parts[2].strip()));
        }
        if (parts.length == 3) {
            throw new IllegalArgumentException("a rule is for one of " + String.join(", ", KINDS));
        }
        String guess = parts[1].matches("\\d+(-\\d+)?") ? "port" : address(parts[1].replaceFirst("/.*", "")).isPresent()
                ? "ip" : parts[1].contains(".") ? "suffix" : LISTS.contains(kind) ? "list" : null;
        if (guess == null) {
            throw new IllegalArgumentException("say what \"" + parts[1] + "\" is: domain, suffix, keyword, process or country");
        }
        return new Rule(on, action, guess, checked(guess, parts[1]));
    }

    private static String checked(String kind, String value) {
        switch (kind) {
            case "domain", "suffix" -> {
                String name;
                try {
                    name = IDN.toASCII(value.replaceFirst("^(\\*\\.|\\.)", "").replaceFirst("\\.$", "")).toLowerCase(Locale.ROOT);
                } catch (IllegalArgumentException e) {
                    name = "";
                }
                // No site ends in a number, so this is an address with a mistake.
                if (!name.matches("[a-z0-9_-]+(\\.[a-z0-9_-]+)*") || name.matches("(.*\\.)?\\d+")) {
                    throw new IllegalArgumentException("\"" + value + "\" is not the name of a site");
                }
                return name;
            }
            case "keyword" -> {
                if (!value.matches("[A-Za-z0-9._-]+")) {
                    throw new IllegalArgumentException("a keyword is a part of a site's name");
                }
                return value.toLowerCase(Locale.ROOT);
            }
            case "ip" -> {
                String[] parts = value.split("/", 2);
                int bits = address(parts[0]).map(a -> a.getAddress().length * 8).orElse(-1);
                if (bits < 0 || parts.length == 2 && !(parts[1].matches("0|[1-9]\\d{0,2}") && Integer.parseInt(parts[1]) <= bits)) {
                    throw new IllegalArgumentException("\"" + value + "\" is not an address or a range such as 192.0.2.0/24");
                }
                return value;
            }
            case "list" -> {
                String name = value.toLowerCase(Locale.ROOT);
                if (!LISTS.contains(name)) {
                    throw new IllegalArgumentException("the lists are " + String.join(", ", LISTS));
                }
                return name;
            }
            case "country" -> {
                // Its official letters are gb, and nobody uses them.
                String code = value.equalsIgnoreCase("uk") ? "gb" : value.toLowerCase(Locale.ROOT);
                if (!List.of(Locale.getISOCountries()).contains(code.toUpperCase(Locale.ROOT))) {
                    throw new IllegalArgumentException("a country has two letters, such as de for Germany");
                }
                return code;
            }
            case "port" -> {
                String[] parts = value.split("-", 2);
                for (String part : parts) {
                    if (!part.matches("\\d{1,5}") || Integer.parseInt(part) < 1 || Integer.parseInt(part) > 65535) {
                        throw new IllegalArgumentException("a port is a number from 1 to 65535, or a range such as 6881-6889");
                    }
                }
                if (parts.length == 2 && Integer.parseInt(parts[0]) > Integer.parseInt(parts[1])) {
                    throw new IllegalArgumentException("the range starts after its end");
                }
                return value;
            }
            default -> {
                if (value.chars().anyMatch(Character::isISOControl) || value.matches(".*(\\s#|\\s{2}).*")) {
                    throw new IllegalArgumentException("only the name of the program can follow; comments have a line of their own");
                }
                return value;
            }
        }
    }

    /** Only addresses in digits, so this never asks a name server. */
    private static Optional<InetAddress> address(String text) {
        if (!text.matches("(0|[1-9]\\d{0,2})(\\.(0|[1-9]\\d{0,2})){3}|[0-9a-fA-F:]*:[0-9a-fA-F:.]*")) {
            return Optional.empty();
        }
        try {
            return Optional.of(InetAddress.ofLiteral(text));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** What the names of a country's sites end in. */
    public List<String> endings() {
        return value.equals("gb") ? List.of(".uk", ".gb") : List.of("." + value);
    }

    /** Whether this needs a list that chiddify downloads. */
    public boolean listed() {
        return kind.equals("list") || kind.equals("country");
    }

    /** Whether a connection to this host and port gets this rule. Nobody knows here which program would make it. */
    public boolean matches(String host, int port) {
        String name = host.toLowerCase(Locale.ROOT);
        return on && switch (kind) {
            case "domain" -> name.equals(value);
            case "suffix" -> name.equals(value) || name.endsWith("." + value);
            case "keyword" -> address(name).isEmpty() && name.contains(value);
            case "ip" -> address(name).filter(this::inRange).isPresent();
            case "port" -> {
                String[] parts = value.split("-", 2);
                yield port >= Integer.parseInt(parts[0]) && port <= Integer.parseInt(parts[parts.length - 1]);
            }
            case "country" -> endings().stream().anyMatch(name::endsWith);
            default -> false;
        };
    }

    private boolean inRange(InetAddress address) {
        String[] parts = value.split("/", 2);
        byte[] range = address(parts[0]).orElseThrow().getAddress();
        byte[] wanted = address.getAddress();
        int bits = parts.length == 2 ? Integer.parseInt(parts[1]) : range.length * 8;
        if (range.length != wanted.length) {
            return false;
        }
        for (int i = 0; i < bits; i++) {
            int mask = 0x80 >> (i % 8);
            if ((range[i / 8] & mask) != (wanted[i / 8] & mask)) {
                return false;
            }
        }
        return true;
    }

    /** Whether an address in digits is on a private network, as the core sees it. */
    public static boolean privateAddress(String host) {
        return address(host).filter(a -> a.isSiteLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress()
                || a.isAnyLocalAddress() || a.isMulticastAddress() || (a.getAddress()[0] & 0xfe) == 0xfc
                && a.getAddress().length == 16).isPresent();
    }

    public Rule withOn(boolean value) {
        return new Rule(value, action, kind, this.value);
    }

    @Override
    public String toString() {
        return (on ? "" : OFF) + action + " " + kind + " " + value;
    }
}
