package io.github.sepgh.chiddify.cli;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.Version;
import io.github.sepgh.chiddify.ui.Ui;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

public final class Main {
    private static final String HELP = """
            chiddify - Hiddify for CUI

              chiddify               open the full-screen interface

            Connection
              up                     connect
              down                   disconnect
              restart                connect again, with the newest servers and settings
              status [--json]        show the connection; exit code 3 when there is none
              use NAME|auto          choose a server, also while connected
              mode rule|global|direct
              tun on [--yes] | off   send the traffic of every program through chiddify, or not
              system-proxy on | off  let the desktop's programs use the proxy, with TUN or without
              env                    print proxy variables: eval "$(chiddify env)"

            Servers
              add LINK|FILE|-        import a link, a subscription or a file; - reads standard input
                  [--name NAME] [--user-agent TEXT] [--json]
              share NAME [--qr|--json]   print a link for other apps; it works like a password
              edit NAME              change a server in your editor
              list [--profile NAME] [--json]
              test [NAME|--all] [--json]

            Profiles
              sub list [--json]
              sub update [NAME] [--due] [--json]
              sub remove|enable|disable NAME

            chiddify itself
              service install        connect as a system service: for TUN, at boot, and after logout
              service uninstall | status
              update [--yes]         look for a new version, check it and install it
              update --check [--json]
              update --rollback      return to the version before

            Help
              logs [-f]              show the core's log
              doctor [--json]        look for problems
              --help, --version

            Exit codes: 0 success, 1 failure, 2 wrong usage, 3 not connected, 4 needs elevation
            """;

    private Main() {}

    public static void main(String[] args) {
        PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8);
        boolean terminal = System.console() != null && System.console().isTerminal();
        int code = run(List.of(args), System.getenv(), System.in, out, err, terminal);
        out.flush();
        System.exit(code);
    }

    static int run(List<String> args, Map<String, String> env, InputStream in, PrintStream out, PrintStream err,
            boolean terminal) {
        try {
            if (args.isEmpty() && terminal) {
                String last = Ui.run(env, (arguments, to, shown) -> run(arguments, env, in, to, to, shown));
                if (!last.isEmpty()) {
                    out.println(last);
                }
                return 0;
            }
            if (args.isEmpty() || List.of("--help", "-h", "help").contains(args.getFirst())
                    || args.subList(1, args.size()).contains("--help")) {
                out.print(HELP);
                return 0;
            }
            if (args.getFirst().equals("--version")) {
                out.println("chiddify " + Version.CURRENT + " with hiddify-core " + Version.CORE);
                return 0;
            }
            String noColour = env.get("NO_COLOR");
            Out output = new Out(out, err, terminal, noColour == null || noColour.isEmpty());
            return new Commands(env, in, output).run(args.getFirst(), args.subList(1, args.size()));
        } catch (Failure e) {
            err.println("chiddify: " + e.getMessage());
            return e.exitCode();
        } catch (RuntimeException e) {
            err.println("chiddify: this is a bug: " + e);
            if (env.containsKey("CHIDDIFY_DEBUG")) {
                e.printStackTrace(err);
            }
            return Failure.GENERAL;
        }
    }
}
