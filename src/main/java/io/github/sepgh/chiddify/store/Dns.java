package io.github.sepgh.chiddify.store;

import java.util.List;
import java.util.Optional;

/**
 * A well-known DNS provider, which the settings can name instead of an address.
 *
 * @param id what the settings file says
 * @param host the name in its certificate, for encrypted lookups at {@code https://host/dns-query}
 */
public record Dns(String id, String title, String address, String host, String about) {
    public static final List<Dns> ALL = List.of(
            new Dns("cloudflare", "Cloudflare", "1.1.1.1", "cloudflare-dns.com", "filters nothing"),
            new Dns("google", "Google", "8.8.8.8", "dns.google", "filters nothing"),
            new Dns("quad9", "Quad9", "9.9.9.9", "dns.quad9.net", "blocks known malware"),
            new Dns("adguard", "AdGuard", "94.140.14.14", "dns.adguard-dns.com", "blocks ads and trackers"),
            new Dns("opendns", "OpenDNS", "208.67.222.222", "doh.opendns.com", "blocks known phishing"));

    public static Optional<Dns> named(String id) {
        return ALL.stream().filter(d -> d.id().equals(id)).findFirst();
    }

    /** The address behind a setting, which is a provider or an address already. */
    public static String address(String value) {
        return named(value).map(Dns::address).orElse(value);
    }
}
