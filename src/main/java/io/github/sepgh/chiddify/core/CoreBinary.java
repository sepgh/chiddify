package io.github.sepgh.chiddify.core;

import io.github.sepgh.chiddify.Failure;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** Finds the hiddify-core program. */
public final class CoreBinary {
    private static final Path INSTALLED = Path.of("/usr/lib/chiddify/hiddify-core");

    private CoreBinary() {}

    public static Path find(Map<String, String> env) {
        String chosen = env.get("CHIDDIFY_CORE");
        if (chosen != null && !chosen.isEmpty()) {
            Path path = Path.of(chosen).toAbsolutePath();
            if (!Files.isExecutable(path)) {
                throw new Failure("CHIDDIFY_CORE is set to " + path + ", which is not a program");
            }
            return path;
        }
        if (Files.isExecutable(INSTALLED)) {
            return INSTALLED;
        }
        for (String directory : env.getOrDefault("PATH", "").split(":")) {
            if (directory.startsWith("/") && Files.isExecutable(Path.of(directory, "hiddify-core"))) {
                return Path.of(directory, "hiddify-core");
            }
        }
        throw new Failure("hiddify-core was not found; reinstall chiddify, or set CHIDDIFY_CORE to its path");
    }
}
