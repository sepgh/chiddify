package io.github.sepgh.chiddify.ui;

import dev.tamboui.backend.panama.PanamaBackend;
import dev.tamboui.tui.TuiConfig;
import dev.tamboui.tui.TuiRunner;
import dev.tamboui.tui.event.Event;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.tui.event.PasteEvent;
import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.app.Actions;
import java.time.Duration;
import java.util.Map;

/** The full-screen interface in a terminal. */
public final class Ui {
    /** Something changed away from the keyboard. */
    private record Change(Runnable run) implements Event {}

    private Ui() {}

    /** Runs until the user quits. @return whether a connection goes on without the interface */
    public static boolean run(Map<String, String> env) {
        String noColour = env.get("NO_COLOR");
        try (TuiRunner runner = TuiRunner.create(TuiConfig.builder().backend(new PanamaBackend()).mouseCapture(true)
                .bracketedPaste(true).noTick().pollTimeout(Duration.ofMillis(250)).build())) {
            App.Jobs jobs = new App.Jobs() {
                @Override
                public Runnable start(Runnable work) {
                    Thread thread = Thread.ofPlatform().daemon().start(work);
                    return thread::interrupt;
                }

                @Override
                public void post(Runnable change) {
                    runner.dispatch(new Change(change));
                }
            };
            Actions actions = new Actions(env);
            Live[] live = new Live[1];
            App app = new App(actions, Look.of(noColour == null || noColour.isEmpty()), jobs, () -> live[0].look());
            live[0] = new Live(actions, app, jobs);
            Thread.ofPlatform().daemon().start(live[0]);
            try {
                runner.run((event, r) -> {
                    boolean draw = handle(app, event);
                    if (app.ended()) {
                        r.quit();
                    }
                    return draw;
                }, frame -> app.render(frame.buffer()));
            } finally {
                live[0].end();
                app.endTest();
            }
            return app.running().isPresent();
        } catch (Failure e) {
            throw e;
        } catch (Exception e) {
            throw new Failure("the interface cannot use this terminal: " + e.getMessage());
        }
    }

    private static boolean handle(App app, Event event) {
        switch (event) {
            case Change change -> change.run().run();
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
