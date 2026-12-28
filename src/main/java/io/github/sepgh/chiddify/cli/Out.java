package io.github.sepgh.chiddify.cli;

import io.github.sepgh.chiddify.Text;
import io.github.sepgh.chiddify.json.Json;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/** Prints results. Colours are the terminal's own 16, and only for a terminal. */
final class Out {
    static final int ERROR = 1;
    static final int SUCCESS = 2;
    static final int WARNING = 3;
    static final int ACCENT = 4;
    static final int SECONDARY = 7;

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
        out.println(paint(SECONDARY, Text.fit(name, 10)) + value);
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

    /** Like {@link #agrees(String, InputStream)}, but the answer is no when it takes too long. */
    boolean agrees(String question, InputStream in, int seconds) {
        AtomicBoolean yes = new AtomicBoolean();
        Thread asking = Thread.ofPlatform().daemon().start(() -> yes.set(agrees(question, in)));
        try {
            asking.join(Duration.ofSeconds(seconds));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return yes.get();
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

    /** A line of a QR code, black on white whatever the theme is. */
    void dots(String line) {
        out.println(terminal ? "\u001b[38;2;255;255;255;48;2;0;0;0m" + line + "\u001b[0m" : line);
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
}
