package io.github.sepgh.chiddify.update;

import io.github.sepgh.chiddify.Failure;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Installs with apt-get, as root. */
final class SystemApt implements Installer.Apt {

    @Override
    public boolean install(Path file, String version, boolean older) {
        List<String> command = new ArrayList<>(List.of("/usr/bin/apt-get", "install", "--yes", "-qq", "--no-remove",
                "-o", "DPkg::Lock::Timeout=60", "-o", "APT::Sandbox::User=root"));
        if (older) {
            command.add("--allow-downgrades");
        }
        command.add(file.toString());
        try {
            int code = clean(new ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.INHERIT)
                    .redirectError(ProcessBuilder.Redirect.INHERIT)).start().waitFor();
            boolean installed = version.equals(installed());
            if (installed && code != 0) {
                // apt also fails when some other package on this system is broken.
                System.err.println("chiddify is installed, but apt reported a problem with another package; see above");
            }
            return installed;
        } catch (IOException e) {
            throw new Failure("cannot run apt-get: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static String installed() throws IOException, InterruptedException {
        Process query = clean(new ProcessBuilder("/usr/bin/dpkg-query", "--show",
                "--showformat=${db:Status-Status} ${Version}", "chiddify")).start();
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
