package io.github.sepgh.chiddify;

import java.util.List;
import java.util.Locale;

/** Numbers as people read them. */
public final class Units {
    private Units() {}

    public static String bytes(long bytes) {
        if (bytes < 1000) {
            return bytes + " B";
        }
        double value = bytes;
        int unit = -1;
        do {
            value /= 1000;
            unit++;
        } while (value >= 999.95 && unit < 4);
        return String.format(Locale.ROOT, "%.1f %s", value, List.of("kB", "MB", "GB", "TB", "PB").get(unit));
    }

    public static String duration(long seconds) {
        long minutes = Math.max(seconds, 0) / 60;
        if (minutes < 1) {
            return "less than a minute";
        }
        long hours = minutes / 60;
        long days = hours / 24;
        if (days > 0) {
            return days + " d " + hours % 24 + " h";
        }
        return hours > 0 ? hours + " h " + minutes % 60 + " min" : minutes + " min";
    }
}
