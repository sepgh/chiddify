package io.github.sepgh.chiddify.cli;

import io.github.sepgh.chiddify.Text;
import io.github.sepgh.chiddify.json.Json;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/** Prints results. Colours are the terminal's own 16, and only for a terminal. */
final class Out {
    static final int ERROR = 1;
    static final int SUCCESS = 2;
    static final int WARNING = 3;
    static final int ACCENT = 4;
    static final int HINT = 8;

    private final PrintStream out;
    private final PrintStream err;
    private final boolean colour;
    private final boolean terminal;

    Out(PrintStream out, PrintStream err, boolean terminal, boolean colour) {
        this.out = out;
        this.err = err;
        this.terminal = terminal;
        this.colour = terminal && colour;
    }

    void line(String text) {
        out.println(text);
    }

    void json(Object value) {
        out.print(Json.pretty(value));
    }

    void field(String name, String value) {
        out.println(paint(HINT, Text.fit(name, 10)) + value);
    }

    /** A remark for a person. It goes to standard error, so that piped output holds results only. */
    void note(String text) {
        err.println(text);
    }

    void progress(int done, int of) {
        progress(done, of, "");
    }

    void progress(int done, int of, String unit) {
        if (terminal) {
            err.print("\r" + (done < of ? done + " of " + of + " " + unit : " ".repeat(24) + "\r"));
            err.flush();
        }
    }

    /** Asks a yes-or-no question. The answer is no unless a person says yes. */
    boolean agrees(String question, InputStream in) {
        err.print(question + " [y/N] ");
        err.flush();
        try {
            String answer = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)).readLine();
            return answer != null && List.of("y", "yes").contains(answer.strip().toLowerCase(Locale.ROOT));
        } catch (IOException e) {
            return false;
        }
    }

    boolean terminal() {
        return terminal;
    }

    String paint(int number, String text) {
        if (!colour) {
            return text;
        }
        return "\u001b[" + (number < 8 ? 30 + number : 82 + number) + "m" + text + "\u001b[0m";
    }

    /** Columns as wide as their content; names longer than 40 columns are cut in a terminal. */
    void table(List<List<String>> rows) {
        if (rows.isEmpty()) {
            return;
        }
        int columns = rows.getFirst().size();
        int[] widths = new int[columns];
        for (List<String> row : rows) {
            for (int i = 0; i < columns; i++) {
                int width = Text.width(row.get(i));
                widths[i] = Math.max(widths[i], terminal ? Math.min(width, 40) : width);
            }
        }
        for (List<String> row : rows) {
            StringBuilder line = new StringBuilder();
            for (int i = 0; i < columns; i++) {
                line.append(Text.fit(row.get(i), widths[i])).append("  ");
            }
            out.println(line.toString().stripTrailing());
        }
    }

    static String bytes(long bytes) {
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

    static String duration(long seconds) {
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
