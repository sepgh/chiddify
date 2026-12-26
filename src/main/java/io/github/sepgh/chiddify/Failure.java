package io.github.sepgh.chiddify;

/** Something went wrong that the user can understand from the message alone. */
public class Failure extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public static final int GENERAL = 1;
    public static final int USAGE = 2;
    public static final int NOT_CONNECTED = 3;
    public static final int NEEDS_ELEVATION = 4;

    private final int exitCode;

    public Failure(String message) {
        this(GENERAL, message);
    }

    public Failure(int exitCode, String message) {
        super(message);
        this.exitCode = exitCode;
    }

    public int exitCode() {
        return exitCode;
    }
}
