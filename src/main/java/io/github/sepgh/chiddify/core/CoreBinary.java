package io.github.sepgh.chiddify.core;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.Version;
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
        throw new Failure("hiddify-core " + Version.CORE + " belongs in " + INSTALLED
                + " and is missing; reinstall chiddify");
    }
}
