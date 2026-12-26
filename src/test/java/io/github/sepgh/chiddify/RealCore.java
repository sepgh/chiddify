package io.github.sepgh.chiddify;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;

/** The pinned core from scripts/fetch-core.sh. Tests that need it are skipped without it. */
public final class RealCore {
    private RealCore() {}

    public static Path path() {
        Path path = Path.of(".core/hiddify-core").toAbsolutePath();
        assumeTrue(Files.isExecutable(path), "run scripts/fetch-core.sh first");
        return path;
    }
}
