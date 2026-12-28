package io.github.sepgh.chiddify.update;

import io.github.sepgh.chiddify.Failure;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Installs with the system's package manager, as root. */
final class SystemPackages implements Installer.Packages {
    private final PackageKind kind;

    SystemPackages(PackageKind kind) {
        this.kind = kind;
    }

    @Override
    public boolean install(Path file, String version, boolean older) {
        List<String> command = kind == PackageKind.DEB ? apt(older) : rpm(older);
        command.add(file.toString());
        try {
            int code = clean(new ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.INHERIT)
                    .redirectError(ProcessBuilder.Redirect.INHERIT)).start().waitFor();
            boolean installed = version.equals(installed());
            if (installed && code != 0) {
                // apt also fails when some other package on this system is broken.
                System.err.println("chiddify is installed, but " + Path.of(command.getFirst()).getFileName()
                        + " reported a problem with another package; see above");
            }
            return installed;
        } catch (IOException e) {
            throw new Failure("cannot run " + command.getFirst() + ": " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static List<String> apt(boolean older) {
        List<String> command = new ArrayList<>(List.of("/usr/bin/apt-get", "install", "--yes", "-qq", "--no-remove",
                "-o", "DPkg::Lock::Timeout=60", "-o", "APT::Sandbox::User=root"));
        if (older) {
            command.add("--allow-downgrades");
        }
        return command;
    }

    /**
     * rpm itself and not dnf, which would first ask its repositories for news: a rollback must work without a network.
     * The package has no signature of rpm's kind; the {@link Installer} has checked the owner's.
     */
    private static List<String> rpm(boolean older) {
        List<String> command = new ArrayList<>(List.of("/usr/bin/rpm", "--upgrade", "--verbose", "--nosignature"));
        if (older) {
            command.add("--oldpackage");
        }
        return command;
    }

    private String installed() throws IOException, InterruptedException {
        List<String> command = kind == PackageKind.DEB
                ? List.of("/usr/bin/dpkg-query", "--show", "--showformat=${db:Status-Status} ${Version}", "chiddify")
                : List.of("/usr/bin/rpm", "--query", "--queryformat=installed %{VERSION}", "chiddify");
        Process query = clean(new ProcessBuilder(command)).start();
        String text = new String(query.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        query.waitFor();
        return text.startsWith("installed ") ? text.substring("installed ".length()) : "";
    }

    private static ProcessBuilder clean(ProcessBuilder builder) {
        Map<String, String> env = builder.environment();
        env.clear();
        env.putAll(Map.of("PATH", "/usr/sbin:/usr/bin:/sbin:/bin", "HOME", "/root", "LC_ALL", "C.UTF-8",
                "DEBIAN_FRONTEND", "noninteractive"));
        return builder;
    }
}
