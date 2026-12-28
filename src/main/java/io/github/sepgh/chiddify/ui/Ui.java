package io.github.sepgh.chiddify.ui;

import dev.tamboui.backend.panama.PanamaBackend;
import dev.tamboui.terminal.KeyboardProtocol;
import dev.tamboui.tui.TuiConfig;
import dev.tamboui.tui.TuiRunner;
import dev.tamboui.tui.event.Event;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.tui.event.PasteEvent;
import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.app.Actions;
import io.github.sepgh.chiddify.store.SafeFiles;
import java.io.ByteArrayOutputStream;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import sun.misc.Signal;
import sun.misc.SignalHandler;

/** The full-screen interface in a terminal. */
public final class Ui implements App.Jobs {
    /** Something changed away from the keyboard. */
    private record Change() implements Event {}

    /** Runs a chiddify command. */
    public interface Commands {
        int run(List<String> arguments, PrintStream out, boolean terminal);
    }

    private final Map<String, String> env;
    private final Commands commands;
    private final Deque<Runnable> changes = new ArrayDeque<>();
    /** Null while something else has the terminal. */
    private TuiRunner runner;
    private PanamaBackend backend;

    private Ui(Map<String, String> env, Commands commands) {
        this.env = env;
        this.commands = commands;
    }

    /** Runs until the user quits. @return what to tell the user then, or "" */
    public static String run(Map<String, String> env, Commands commands) {
        try {
            return new Ui(env, commands).run();
        } catch (Failure e) {
            throw e;
        } catch (Exception e) {
            throw new Failure("the interface cannot use this terminal: " + e.getMessage());
        }
    }

    private String run() throws Exception {
        String noColour = env.get("NO_COLOR");
        Actions actions = new Actions(env);
        Live[] live = new Live[1];
        App app = new App(actions, Look.of(noColour == null || noColour.isEmpty()), this, () -> live[0].look(), arguments -> {
            ByteArrayOutputStream text = new ByteArrayOutputStream();
            commands.run(arguments, new PrintStream(text, true, StandardCharsets.UTF_8), false);
            return text.toString(StandardCharsets.UTF_8);
        }, this::copy);
        live[0] = new Live(actions, app, this);
        start(live[0]);
        try {
            while (true) {
                show(app);
                Optional<App.Aside> aside = app.takeAside();
                if (app.ended() || aside.isEmpty()) {
                    break;
                }
                outside(app, aside.get());
                if (replaced()) {
                    return "chiddify itself has changed. Start it again to use the new version.";
                }
            }
        } finally {
            live[0].end();
            app.endTest();
        }
        return app.running().isPresent()
                ? "The connection keeps running. Open chiddify again with: chiddify, disconnect with: chiddify down" : "";
    }

    /** Shows the interface until the user quits or wants something outside it. */
    private void show(App app) throws Exception {
        PanamaBackend terminal = new PanamaBackend();
        try (TuiRunner now = TuiRunner.create(TuiConfig.builder().backend(terminal).mouseCapture(true).bracketedPaste(true)
                .keyboardProtocol(KeyboardProtocol.LEGACY).noTick().pollTimeout(Duration.ofMillis(250)).build())) {
            synchronized (changes) {
                runner = now;
                backend = terminal;
                changes.notifyAll();
            }
            try {
                apply();
                now.run((event, r) -> {
                    boolean draw = handle(app, event);
                    if (app.ended() || app.hasAside()) {
                        r.quit();
                    }
                    return draw;
                }, frame -> app.render(frame.buffer()));
            } finally {
                synchronized (changes) {
                    runner = null;
                    backend = null;
                }
            }
        }
    }

    @Override
    public Runnable start(Runnable work) {
        Thread thread = Thread.ofPlatform().daemon().start(work);
        return thread::interrupt;
    }

    /** Waits while something else has the terminal, so nothing piles up behind an editor that stays open. */
    @Override
    public void post(Runnable change) {
        synchronized (changes) {
            try {
                while (runner == null) {
                    changes.wait();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            changes.add(change);
            if (runner != null) {
                runner.dispatch(new Change());
            }
        }
    }

    private void apply() {
        while (true) {
            Runnable change;
            synchronized (changes) {
                change = changes.poll();
            }
            if (change == null) {
                return;
            }
            change.run();
        }
    }

    private void outside(App app, App.Aside aside) throws IOException, InterruptedException {
        switch (aside) {
            case App.Aside.Edit edit -> {
                if (!Files.exists(edit.file())) {
                    SafeFiles.write(edit.file(), edit.example());
                }
                long before = app.actions().changed();
                String editor = env.getOrDefault("VISUAL", env.getOrDefault("EDITOR", ""));
                // Ctrl+C is for the editor now. A handler that does nothing is not passed on to it, unlike ignoring.
                SignalHandler interrupt = Signal.handle(new Signal("INT"), signal -> { });
                SignalHandler quit = Signal.handle(new Signal("QUIT"), signal -> { });
                int code;
                try {
                    code = new ProcessBuilder("/bin/sh", "-c", editor.isBlank()
                        ? "for e in editor nano vi; do command -v $e >/dev/null && exec $e \"$1\"; done; exit 127"
                        : editor + " \"$1\"", "sh", edit.file().toString()).inheritIO().start().waitFor();
                } finally {
                    Signal.handle(new Signal("INT"), interrupt);
                    Signal.handle(new Signal("QUIT"), quit);
                }
                if (code == 127) {
                    app.problem("There is no editor. Set EDITOR to the one you want");
                    return;
                }
                boolean changed = app.actions().changed() != before;
                if (changed) {
                    app.notice("Saved" + app.waiting());
                }
                app.reload();
            }
            case App.Aside.Command command -> {
                PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
                commands.run(command.arguments(), out, true);
                out.print("\nPress Enter to go back. ");
                out.flush();
                for (int c = System.in.read(); c >= 0 && c != '\n';) {
                    c = System.in.read();
                }
                app.back();
            }
        }
    }

    /** Whether an update has put another program in the place of this one. */
    private static boolean replaced() {
        try {
            return Files.readSymbolicLink(Path.of("/proc/self/exe")).toString().endsWith(" (deleted)");
        } catch (IOException e) {
            return false;
        }
    }

    /** With the desktop's program when there is one, else the terminal does it, which also works through SSH. */
    private void copy(String text) {
        if (env.containsKey("WAYLAND_DISPLAY")) {
            try {
                Process process = new ProcessBuilder("wl-copy").redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.DISCARD).start();
                try (OutputStream in = process.getOutputStream()) {
                    in.write(text.getBytes(StandardCharsets.UTF_8));
                }
                if (process.waitFor(2, TimeUnit.SECONDS) && process.exitValue() == 0) {
                    return;
                }
            } catch (IOException e) {
                // It is not installed.
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        try {
            backend.writeRaw("\u001b]52;c;" + Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)) + "\u0007");
            backend.flush();
        } catch (IOException e) {
            throw new Failure("cannot copy: " + e.getMessage());
        }
    }

    private boolean handle(App app, Event event) {
        switch (event) {
            case Change change -> apply();
            case PasteEvent paste -> app.paste(paste.text());
            case KeyEvent key -> {
                String name = name(key);
                if (key.isRelease() || name.isEmpty()) {
                    return false;
                }
                app.key(name);
            }
            case MouseEvent mouse -> {
                switch (mouse.kind()) {
                    case PRESS -> {
                        if (!mouse.isLeftButton()) {
                            return false;
                        }
                        app.click(mouse.x(), mouse.y());
                    }
                    case SCROLL_UP -> app.scroll(-3);
                    case SCROLL_DOWN -> app.scroll(3);
                    default -> {
                        return false;
                    }
                }
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    /** The key as people write it, or "" for one that means nothing here. */
    static String name(KeyEvent key) {
        if (key.hasAlt() || key.hasSuper() || key.hasMeta() || key.hasHyper()) {
            return "";
        }
        return switch (key.code()) {
            case CHAR -> {
                String text = key.string();
                yield key.hasCtrl() ? "Ctrl+" + text.toLowerCase(java.util.Locale.ROOT) : text.equals(" ") ? "Space" : text;
            }
            case ENTER, KP_ENTER -> "Enter";
            case ESCAPE -> "Esc";
            case TAB -> key.hasShift() ? "Shift+Tab" : "Tab";
            case BACKSPACE -> "Backspace";
            case DELETE -> "Delete";
            case UP -> "Up";
            case DOWN -> "Down";
            case LEFT -> "Left";
            case RIGHT -> "Right";
            case HOME -> "Home";
            case END -> "End";
            case PAGE_UP -> "PageUp";
            case PAGE_DOWN -> "PageDown";
            default -> "";
        };
    }
}
