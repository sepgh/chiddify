package io.github.sepgh.chiddify.cli;

import io.github.sepgh.chiddify.Failure;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import sun.misc.Signal;
import sun.misc.SignalHandler;

/** Runs a part of a command as root: the installed program starts itself again through sudo. */
final class Elevated {
    static final String PROGRAM = "/usr/bin/chiddify";
    /** The root part failed and said why. sudo itself ends with 1. */
    private static final int ROOT_FAILED = 5;

    private Elevated() {}

    /**
     * @param name of the command that the user gave
     * @param repair what to say when it was interrupted
     */
    static void run(Out out, String name, String repair, List<String> what) {
        try {
            if (!Path.of("/proc/self/exe").toRealPath().equals(Path.of(PROGRAM))) {
                throw new Failure("only the installed package can do this; this is another copy of chiddify");
            }
        } catch (IOException e) {
            throw new Failure("only the installed package can do this; this is another copy of chiddify");
        }
        List<String> command = new ArrayList<>();
        if (!root()) {
            out.note("This needs administrator rights, for this step only.");
            command.addAll(List.of("sudo", "--"));
        }
        command.add(PROGRAM);
        command.addAll(what);
        // Ctrl-C belongs to sudo's question now. After that, the root part ignores it.
        SignalHandler before = Signal.handle(new Signal("INT"), signal -> { });
        try {
            int code = new ProcessBuilder(command).inheritIO().start().waitFor();
            if (code == ROOT_FAILED) {
                throw new Failure("chiddify was not changed as asked; the reason is above");
            }
            if (code > 1) {
                throw new Failure("this was interrupted (" + code + "). " + repair);
            }
            if (code != 0) {
                throw new Failure(Failure.NEEDS_ELEVATION, "nothing was changed: sudo did not allow it");
            }
        } catch (IOException e) {
            throw new Failure(Failure.NEEDS_ELEVATION, "nothing was changed: sudo is missing; as root, run: chiddify " + name);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Failure("interrupted");
        } finally {
            Signal.handle(new Signal("INT"), before);
        }
    }

    /** The part behind sudo. */
    static int asRoot(String name, Runnable work) {
        if (!root()) {
            throw new Failure(Failure.USAGE, "this is a part of: chiddify " + name);
        }
        // Half a change is worse than a late answer to Ctrl-C or to a closed terminal. Other programs inherit this.
        Signal.handle(new Signal("INT"), SignalHandler.SIG_IGN);
        Signal.handle(new Signal("HUP"), SignalHandler.SIG_IGN);
        try {
            work.run();
            return 0;
        } catch (RuntimeException e) {
            throw new Failure(ROOT_FAILED, e instanceof Failure ? e.getMessage() : "this is a bug: " + e);
        }
    }

    static boolean root() {
        try {
            return Files.getAttribute(Path.of("/proc/self"), "unix:uid").equals(0);
        } catch (IOException e) {
            return false;
        }
    }
}
