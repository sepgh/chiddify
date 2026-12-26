package io.github.sepgh.chiddify.store;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.json.JsonException;
import io.github.sepgh.chiddify.model.State;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.function.UnaryOperator;

/** Reads and changes the saved state. Changes from several chiddify processes are made one at a time. */
public final class StateStore {
    private final Paths paths;

    public StateStore(Paths paths) {
        this.paths = paths;
    }

    public State read() {
        try {
            if (!Files.exists(paths.stateFile())) {
                return State.empty();
            }
            return State.fromJson(Json.parseObject(Files.readString(paths.stateFile())));
        } catch (JsonException e) {
            throw new Failure("the saved data in " + paths.stateFile() + " is damaged: " + e.getMessage());
        } catch (IOException e) {
            throw new Failure("cannot read " + paths.stateFile() + ": " + e.getMessage());
        }
    }

    public synchronized State update(UnaryOperator<State> change) {
        try {
            SafeFiles.directory(paths.state());
            try (FileChannel channel = FileChannel.open(paths.lockFile(), StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE); FileLock lock = channel.lock()) {
                State changed = change.apply(read());
                SafeFiles.write(paths.stateFile(), Json.pretty(changed.toJson()));
                return changed;
            }
        } catch (IOException e) {
            throw new Failure("cannot save to " + paths.state() + ": " + e.getMessage());
        }
    }
}
