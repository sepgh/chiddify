package io.github.sepgh.chiddify.store;

import io.github.sepgh.chiddify.model.Rule;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * The ready-made lists that rules use, as files for the core. The core does not start when one is missing, and it reads a
 * file again when it changes. So an empty list is there from the start, and the real one comes through the connection.
 *
 * @param directory where they are
 */
public record Lists(Path directory) {
    private static final String SITES = "geosite-";
    private static final String ADDRESSES = "geoip-";
    private static final String HIDDIFY = "https://raw.githubusercontent.com/hiddify/hiddify-geo/rule-set/";
    private static final String SAGERNET = "https://raw.githubusercontent.com/SagerNet/sing-geoip/rule-set/";
    /** The project has files for a few more, but those are copies of another country's list. */
    private static final List<String> COUNTRIES_WITH_SITES = List.of("cn", "ir", "ru");
    /** Tiny or empty places that the list of addresses does not know. */
    private static final List<String> WITHOUT_ADDRESSES = List.of("bv", "cc", "cx", "eh", "gs", "hm", "pn", "sh", "sj", "tf", "um");
    private static final byte[] MARK = {'S', 'R', 'S'};
    /** The newest format that the core reads. */
    private static final int NEWEST = 4;
    private static final int LARGEST = 100 * 1024 * 1024;
    private static final long WEEK = 7 * 24 * 3_600_000L;

    /** Downloads a file. */
    public interface Source {
        byte[] get(URI address) throws IOException;
    }

    /** The lists of sites that a rule needs. */
    public static List<String> sites(Rule rule) {
        return switch (rule.kind()) {
            case "list" -> List.of(SITES + switch (rule.value()) {
                case "ads" -> "category-ads-all";
                case "miners" -> "cryptominers";
                default -> rule.value();
            });
            case "country" -> COUNTRIES_WITH_SITES.contains(rule.value()) ? List.of(SITES + rule.value()) : List.of();
            default -> List.of();
        };
    }

    /** The lists of addresses that a rule needs. */
    public static List<String> addresses(Rule rule) {
        boolean known = switch (rule.kind()) {
            case "country" -> !WITHOUT_ADDRESSES.contains(rule.value());
            case "list" -> List.of("malware", "phishing").contains(rule.value());
            default -> false;
        };
        return known ? List.of(ADDRESSES + rule.value()) : List.of();
    }

    /** All that these rules need, each one once. */
    public static Set<String> needed(List<Rule> rules) {
        Set<String> names = new LinkedHashSet<>();
        rules.stream().filter(Rule::on).forEach(rule -> {
            names.addAll(sites(rule));
            names.addAll(addresses(rule));
        });
        return names;
    }

    static URI address(String name) {
        String country = name.substring(name.indexOf('-') + 1);
        if (country.length() != 2) {
            return URI.create(HIDDIFY + "block/" + name + ".srs");
        }
        return URI.create(name.startsWith(SITES) ? HIDDIFY + "country/" + name + ".srs" : SAGERNET + name + ".srs");
    }

    public Path file(String name) {
        return directory.resolve(name + ".srs");
    }

    /** Puts an empty list where one is missing, so that the core starts. */
    public void prepare(List<Rule> rules) throws IOException {
        for (String name : needed(rules)) {
            if (!Files.exists(file(name))) {
                SafeFiles.write(file(name), empty());
            }
        }
    }

    private static byte[] empty() throws IOException {
        ByteArrayOutputStream list = new ByteArrayOutputStream();
        list.write(MARK);
        list.write(1);
        try (OutputStream content = new DeflaterOutputStream(list)) {
            // The number of rules.
            content.write(0);
        }
        return list.toByteArray();
    }

    /** The lists that are still empty, and with {@code old} also those from more than a week ago. */
    public List<String> due(List<Rule> rules, boolean old) {
        return needed(rules).stream().filter(name -> {
            long size = file(name).toFile().length();
            long changed = file(name).toFile().lastModified();
            return size < 32 || old && System.currentTimeMillis() - changed > WEEK;
        }).toList();
    }

    /** Downloads one list. The old one stays when that does not work. */
    public void download(String name, Source source) throws IOException {
        byte[] list = source.get(address(name));
        check(list);
        SafeFiles.write(file(name), list);
    }

    /** The core does not start with a broken list. */
    static void check(byte[] list) throws IOException {
        if (list.length < 5 || list[0] != MARK[0] || list[1] != MARK[1] || list[2] != MARK[2] || list[3] < 1 || list[3] > NEWEST) {
            throw new IOException("this is not a rule list");
        }
        try (InflaterInputStream content = new InflaterInputStream(new ByteArrayInputStream(list, 4, list.length - 4))) {
            byte[] part = new byte[65536];
            long size = 0;
            for (int n; (n = content.read(part)) >= 0;) {
                size += n;
                if (size > LARGEST) {
                    throw new IOException("the rule list is too large");
                }
            }
        } catch (java.util.zip.ZipException | java.io.EOFException e) {
            throw new IOException("the rule list is damaged");
        }
    }

    /** Deletes the lists that no rule needs any more. Only for a core that is about to start: a running one needs its own. */
    public void sweep(List<Rule> rules) throws IOException {
        Set<String> needed = needed(rules);
        if (Files.isDirectory(directory)) {
            try (Stream<Path> all = Files.list(directory)) {
                all.filter(f -> f.toString().endsWith(".srs")).filter(f -> !needed.contains(f.getFileName().toString().replace(".srs", "")))
                        .forEach(f -> f.toFile().delete());
            }
        }
    }
}
