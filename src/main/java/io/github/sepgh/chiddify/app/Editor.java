package io.github.sepgh.chiddify.app;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import sun.misc.Signal;
import sun.misc.SignalHandler;

/** The user's editor. */
public final class Editor {
    /** There is no editor. */
    public static final int MISSING = 127;

    private Editor() {}

    /** Opens a file and waits for the end. */
    public static int open(Map<String, String> env, Path file) throws IOException {
        String editor = env.getOrDefault("VISUAL", env.getOrDefault("EDITOR", ""));
        // Ctrl+C is for the editor now. A handler that does nothing is not passed on to it, unlike ignoring.
        SignalHandler interrupt = Signal.handle(new Signal("INT"), signal -> { });
        SignalHandler quit = Signal.handle(new Signal("QUIT"), signal -> { });
        try {
            return new ProcessBuilder("/bin/sh", "-c", editor.isBlank()
                    ? "for e in editor nano vi; do command -v $e >/dev/null && exec $e \"$1\"; done; exit 127"
                    : editor + " \"$1\"", "sh", file.toString()).inheritIO().start().waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return 1;
        } finally {
            Signal.handle(new Signal("INT"), interrupt);
            Signal.handle(new Signal("QUIT"), quit);
        }
    }
}
