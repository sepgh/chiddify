package io.github.sepgh.chiddify.cli;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.app.Actions;
import io.github.sepgh.chiddify.core.CoreService;
import io.github.sepgh.chiddify.core.SystemService;
import io.github.sepgh.chiddify.store.Paths;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** {@code chiddify service} and {@code chiddify tun}. */
final class ServiceCommands {
    /** Not for people, so the help does not list it. */
    static final String AS_ROOT = "service-as-root";
    /** How long to wait for an answer before TUN is turned off again. */
    private static final int ANSWER_SECONDS = 15;

    private final Map<String, String> env;
    private final Actions actions;
    private final InputStream in;
    private final Out out;

    ServiceCommands(Map<String, String> env, Actions actions, InputStream in, Out out) {
        this.env = env;
        this.actions = actions;
        this.in = in;
        this.out = out;
    }

    int service(List<String> rest) {
        Arguments arguments = new Arguments("service", rest, Set.of(), Set.of());
        switch (arguments.one("install, uninstall or status")) {
            case "install" -> install();
            case "uninstall" -> uninstall();
            case "status" -> {
                boolean installed = SystemService.installed(actions.paths());
                out.field("Service", installed ? "system service" : "your own systemd session");
                out.field("At boot", !installed ? "no" : actions.settings().atBoot() ? "connects"
                        : "no; to change that, set at_boot = yes in the settings");
                out.field("TUN", actions.state().tun() ? "on" : installed ? "off" : "off; it needs the system service");
            }
            default -> throw arguments.usage("tell it install, uninstall or status");
        }
        return 0;
    }

    private void install() {
        if (Elevated.root()) {
            throw new Failure("run this as the user who will use chiddify, without sudo; it asks for the password itself");
        }
        Paths paths = actions.paths();
        // Finds names that do not work before anybody types a password.
        new SystemService(System.getProperty("user.name"), paths);
        CoreService old = actions.service(false);
        boolean connected = old.exists();
        Elevated.run(out, "service install", "Try again.",
                List.of(AS_ROOT, "install", paths.state().toString(), paths.config().toString()));
        // The connection goes on until here, so nothing is lost when nobody types the password.
        if (connected) {
            actions.moveFrom(old);
        }
        out.line(out.paint(Out.SUCCESS, "The system service is installed.") + (connected ? " You are connected through it." : ""));
        out.line("Its connection stays when you log out. For TUN: chiddify tun on");
    }

    private void uninstall() {
        if (!SystemService.installed(actions.paths())) {
            out.line("The system service is not installed.");
            return;
        }
        boolean connected = actions.service(false).exists();
        // This ends the connection, after the password.
        Elevated.run(out, "service uninstall", "Try again.", List.of(AS_ROOT, "uninstall"));
        actions.tunOff();
        if (connected) {
            actions.up();
        }
        out.line("The system service is gone. Your servers and settings are still here.");
    }

    int asRoot(List<String> what) {
        return Elevated.asRoot("service install", () -> {
            if (what.equals(List.of("uninstall"))) {
                SystemService.uninstall();
            } else if (what.size() == 3 && what.getFirst().equals("install")) {
                String user = env.getOrDefault("SUDO_USER", "root");
                if (user.equals("root")) {
                    throw new Failure("run this as the user who will use chiddify, not as root");
                }
                Path state = Path.of(what.get(1));
                new SystemService(user, new Paths(Path.of(what.get(2)), state, state, state)).install();
            } else {
                throw new Failure("this is a part of: chiddify service install");
            }
        });
    }

    int tun(List<String> rest) {
        Arguments arguments = new Arguments("tun", rest, Set.of("--yes"), Set.of());
        switch (arguments.one("on or off")) {
            case "on" -> on(arguments.has("--yes"));
            case "off" -> out.line(actions.tunOff() ? "TUN is off. The connection goes on as a proxy." : "TUN is off.");
            default -> throw arguments.usage("tell it on or off");
        }
        return 0;
    }

    void namesProblem() {
        actions.namesProblem().ifPresent(p -> out.note(out.paint(Out.WARNING, "Careful: ") + p + "."));
    }

    private void on(boolean yes) {
        if (actions.running().filter(r -> r.tun()).isPresent() && actions.state().tun()) {
            out.line("TUN is on already.");
            return;
        }
        if (!yes && !out.terminal()) {
            throw new Failure("nobody can answer here; to turn TUN on without a question, add --yes");
        }
        if (actions.state().active().isEmpty()) {
            throw new Failure("there are no servers yet; add some with: chiddify add LINK");
        }
        List<String> others = Actions.otherTunnels();
        if (!others.isEmpty()) {
            out.note(out.paint(Out.WARNING, "Another program has a tunnel already") + " (" + String.join(", ", others)
                    + "). Two that take all traffic do not work together.");
        }
        if (!SystemService.installed(actions.paths())) {
            out.line("TUN needs chiddify's system service, which an administrator installs once.");
            if (!yes && !out.agrees("Install it now?", in)) {
                out.line("Nothing was changed.");
                return;
            }
            install();
        } else if (actions.serviceOutdated()) {
            out.line("The system service is from an older version of chiddify, and TUN needs the new one.");
            if (!yes && !out.agrees("Renew it now?", in)) {
                out.line("Nothing was changed.");
                return;
            }
            install();
        }
        actions.tryTun();
        out.line(out.paint(Out.SUCCESS, "TUN is on.") + " The traffic of every program goes through chiddify now.");
        namesProblem();
        if (!yes && !out.agrees("Does your network still work? Without an answer, TUN goes off again in " + ANSWER_SECONDS
                + " seconds. Keep it?", in, ANSWER_SECONDS)) {
            out.line("");
            actions.tunOff();
            out.line("TUN is off again. The connection goes on as a proxy.");
            return;
        }
        actions.keepTun();
        out.line("TUN stays on, also for later connections. To turn it off: chiddify tun off");
    }
}
