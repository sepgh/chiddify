package io.github.sepgh.chiddify.cli;

import io.github.sepgh.chiddify.Failure;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Words and options of one command. Anything the command does not know is an error. */
final class Arguments {
    private final String command;
    private final List<String> words = new ArrayList<>();
    private final Map<String, String> options = new HashMap<>();

    /**
     * @param flags options without a value
     * @param valued options with a value
     */
    Arguments(String command, List<String> arguments, Set<String> flags, Set<String> valued) {
        this.command = command;
        boolean onlyWords = false;
        for (int i = 0; i < arguments.size(); i++) {
            String argument = arguments.get(i);
            if (onlyWords || !argument.startsWith("-") || argument.equals("-")) {
                words.add(argument);
            } else if (argument.equals("--")) {
                onlyWords = true;
            } else {
                int equals = argument.indexOf('=');
                String name = equals < 0 ? argument : argument.substring(0, equals);
                if (flags.contains(name) && equals < 0) {
                    options.put(name, "");
                } else if (valued.contains(name) && equals >= 0) {
                    options.put(name, argument.substring(equals + 1));
                } else if (valued.contains(name) && i + 1 < arguments.size()) {
                    options.put(name, arguments.get(++i));
                } else {
                    throw usage((valued.contains(name) ? "a value is missing for " : "unknown option ") + name);
                }
            }
        }
    }

    boolean has(String option) {
        return options.containsKey(option);
    }

    String value(String option) {
        return options.get(option);
    }

    void none() {
        if (!words.isEmpty()) {
            throw usage("unexpected \"" + words.getFirst() + "\"");
        }
    }

    /** The only word, which may be missing when {@code what} is null. */
    String one(String what) {
        if (words.size() > 1) {
            throw usage("unexpected \"" + words.get(1) + "\"; put names with spaces in quotes");
        }
        if (words.isEmpty() && what != null) {
            throw usage("tell it " + what);
        }
        return words.isEmpty() ? null : words.getFirst();
    }

    Failure usage(String problem) {
        return new Failure(Failure.USAGE, command + ": " + problem + "; see: chiddify --help");
    }
}
