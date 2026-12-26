package io.github.sepgh.chiddify.importer;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.Text;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.json.JsonException;
import io.github.sepgh.chiddify.store.SafeFiles;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Runs {@code hiddify-core parse}, which reads foreign formats and checks the core's own. */
public final class CoreParser {
    private static final int SECONDS = 60;
    private static final Pattern INVALID = Pattern.compile(
            "(?m)^ERROR.*? initialize (?:outbound|endpoint)/[^\\[\\n]*\\[(.*?)\\]: (.*)$");

    /** The core did not accept the text. The message is the core's reason. */
    public static final class Refused extends Exception {
        private static final long serialVersionUID = 1L;

        Refused(String reason) {
            super(reason);
        }
    }

    private final Path binary;
    private final Path work;

    /** @param work a private directory for short-lived files */
    public CoreParser(Path binary, Path work) {
        this.binary = binary;
        this.work = work;
        SafeFiles.sweep(work);
    }

    /** The core's view of the text: a config with outbounds and endpoints. */
    public Map<String, Object> parse(String text) throws Refused {
        Path input = null;
        Path output = null;
        try {
            input = SafeFiles.temporary(work, text);
            output = SafeFiles.temporary(work, "");
            Finished run = run("parse", input.toString(), "-o", output.toString());
            if (run.exitCode() != 0) {
                throw new Refused(reason(run.log()));
            }
            return Json.parseObject(Files.readString(output));
        } catch (JsonException e) {
            throw new Refused("the core gave an answer that chiddify does not understand");
        } catch (IOException e) {
            throw new Failure("cannot use " + work + ": " + e.getMessage());
        } finally {
            SafeFiles.delete(input);
            SafeFiles.delete(output);
        }
    }

    /**
     * Which of these outbounds and endpoints the core cannot use, by tag, and why.
     *
     * <p>The core only says so in its log when it starts. This starts it with a port it is not allowed to
     * listen on: it creates every server, reports the bad ones and stops before it connects anywhere.
     */
    public Map<String, String> invalid(List<Object> outbounds, List<Object> endpoints) {
        Map<String, String> reasons = new HashMap<>();
        Path input = null;
        try {
            List<Object> all = new ArrayList<>(outbounds);
            all.add(Json.object("type", "direct", "tag", "chiddify-check"));
            input = SafeFiles.temporary(work, Json.write(Json.object(
                    "log", Json.object("level", "error"),
                    "inbounds", List.of(Json.object("type", "mixed", "listen", "192.0.2.1", "listen_port", 1L)),
                    "endpoints", endpoints, "outbounds", all)));
            Finished run = run("srun", "-c", input.toString());
            Matcher matcher = INVALID.matcher(run.log());
            while (matcher.find()) {
                reasons.put(matcher.group(1), Text.name(matcher.group(2)));
            }
            return reasons;
        } catch (IOException e) {
            throw new Failure("cannot use " + work + ": " + e.getMessage());
        } catch (Refused e) {
            return reasons;
        } finally {
            SafeFiles.delete(input);
        }
    }

    private record Finished(int exitCode, String log) {}

    private Finished run(String... arguments) throws Refused, IOException {
        List<String> command = new ArrayList<>(List.of(binary.toString()));
        command.addAll(List.of(arguments));
        Path log = SafeFiles.temporary(work, "");
        try {
            Process process;
            try {
                process = new ProcessBuilder(command).directory(work.toFile()).redirectErrorStream(true)
                        .redirectOutput(log.toFile()).redirectInput(Path.of("/dev/null").toFile()).start();
            } catch (IOException e) {
                throw new Failure("cannot run " + binary + ": " + e.getMessage());
            }
            Thread cleanup = new Thread(process::destroyForcibly);
            Runtime.getRuntime().addShutdownHook(cleanup);
            try {
                if (!process.waitFor(SECONDS, TimeUnit.SECONDS)) {
                    throw new Refused("the core took too long");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new Failure("interrupted");
            } finally {
                process.destroyForcibly();
                try {
                    Runtime.getRuntime().removeShutdownHook(cleanup);
                } catch (IllegalStateException e) {
                    // The program is ending, and the hook runs.
                }
            }
            String text = new String(Files.readAllBytes(log), StandardCharsets.UTF_8);
            return new Finished(process.exitValue(), text.replaceAll("\u001b\\[[0-9;]*m", ""));
        } finally {
            SafeFiles.delete(log);
        }
    }

    static String reason(String log) {
        List<String> lines = log.lines().filter(l -> l.startsWith("FATAL")).toList();
        String last = lines.isEmpty() ? "" : lines.getLast();
        String reason = last.replaceFirst("^FATAL\\[\\d+\\]\\s*", "")
                .replaceFirst("^(config check failed: )?(\\[\\w+Parser\\] )?(invalid sing-box config: )?:? ?", "")
                .replaceFirst("^initialize (outbound|endpoint)/[^\\[]*\\[.*?\\]: ", "")
                .replaceFirst("^(outbounds|endpoints)\\[[^\\]]*\\]\\.?: ?", "");
        reason = Text.name(reason);
        return reason.isEmpty() ? "not understood by the core" : reason;
    }
}
