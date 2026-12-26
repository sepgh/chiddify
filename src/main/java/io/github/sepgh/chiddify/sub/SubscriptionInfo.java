package io.github.sepgh.chiddify.sub;

import io.github.sepgh.chiddify.Text;
import io.github.sepgh.chiddify.model.Usage;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a provider says about a subscription, in headers or in {@code #key: value} lines on top of the
 * body. Anything malformed is treated as if it was not there. Every field may be null; hours is then 0.
 */
public record SubscriptionInfo(String title, Usage usage, long intervalHours, String supportUrl, String webPage) {
    private static final Pattern LINE = Pattern.compile("^(?:#|//)\\s*([A-Za-z-]+)\\s*:\\s*(.+)$");
    private static final Pattern FILE_NAME =
            Pattern.compile("(?i)filename\\*?\\s*=\\s*(?:UTF-8'[^']*')?\"?([^\";]+)\"?");

    /** @param headers names in lower case */
    static SubscriptionInfo read(Map<String, String> headers, String body) {
        Map<String, String> all = new HashMap<>();
        String text = body.contains("://") ? body : Text.base64(body).orElse(body);
        for (String line : (Iterable<String>) text.lines().limit(30)::iterator) {
            Matcher matcher = LINE.matcher(line.strip());
            if (matcher.matches()) {
                all.putIfAbsent(matcher.group(1).toLowerCase(Locale.ROOT), matcher.group(2).strip());
            }
        }
        all.putAll(headers);
        return new SubscriptionInfo(title(all), usage(all.get("subscription-userinfo")),
                hours(all.get("profile-update-interval")), web(all.get("support-url")),
                web(all.get("profile-web-page-url")));
    }

    private static String title(Map<String, String> all) {
        String title = all.get("profile-title");
        if (title != null) {
            String plain = title;
            if (title.regionMatches(true, 0, "base64:", 0, 7)) {
                plain = Text.base64(title.substring(7)).orElse("");
            }
            plain = Text.name(plain);
            if (!plain.isEmpty()) {
                return plain;
            }
        }
        Matcher matcher = FILE_NAME.matcher(all.getOrDefault("content-disposition", ""));
        if (matcher.find()) {
            String name = Text.name(Text.percentDecode(matcher.group(1)).replaceFirst("(?i)\\.(ya?ml|txt|json|conf)$", ""));
            return name.isEmpty() ? null : name;
        }
        return null;
    }

    private static Usage usage(String text) {
        if (text == null) {
            return null;
        }
        Map<String, Long> values = new HashMap<>();
        for (String part : text.split(";")) {
            String[] pair = part.split("=", 2);
            if (pair.length == 2 && pair[1].strip().matches("\\d{1,18}(\\.\\d*)?")) {
                values.put(pair[0].strip().toLowerCase(Locale.ROOT), Long.valueOf(pair[1].strip().replaceFirst("\\..*", "")));
            }
        }
        return values.isEmpty() ? null : new Usage(values.getOrDefault("upload", -1L), values.getOrDefault("download", -1L),
                values.getOrDefault("total", -1L), values.getOrDefault("expire", -1L));
    }

    private static long hours(String text) {
        if (text != null && text.matches("\\d{1,4}")) {
            long hours = Long.parseLong(text);
            return hours >= 1 && hours <= 8760 ? hours : 0;
        }
        return 0;
    }

    private static String web(String text) {
        return text != null && text.matches("(?i)https?://[^\\s\\p{Cntrl}]{1,500}") ? text : null;
    }
}
