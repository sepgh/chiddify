package io.github.sepgh.chiddify.store;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.model.Rule;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The user's rules file: a rule on each line, the first one that fits counts, with # for comments. A comment belongs to
 * the rule below it and moves with it.
 */
public record Rules(List<Entry> entries, List<String> end) {
    public record Entry(List<String> comments, Rule rule) {}

    public static Rules read(Path file) {
        List<String> lines;
        try {
            lines = Files.exists(file) ? Files.readAllLines(file) : List.of();
        } catch (IOException e) {
            throw new Failure("cannot read " + file + ": " + e.getMessage());
        }
        List<Entry> entries = new ArrayList<>();
        List<String> comments = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).strip();
            if (line.isEmpty() || line.startsWith("#")) {
                comments.add(line);
                continue;
            }
            try {
                entries.add(new Entry(List.copyOf(comments), Rule.parse(line)));
                comments.clear();
            } catch (IllegalArgumentException e) {
                throw new Failure(file + ", line " + (i + 1) + ": " + e.getMessage());
            }
        }
        return new Rules(List.copyOf(entries), List.copyOf(comments));
    }

    public List<Rule> rules() {
        return entries.stream().map(Entry::rule).toList();
    }

    public Rules with(int index, Rule rule) {
        List<Entry> changed = new ArrayList<>(entries);
        if (index == changed.size()) {
            changed.add(new Entry(List.of(), rule));
        } else {
            changed.set(index, new Entry(changed.get(index).comments(), rule));
        }
        return new Rules(List.copyOf(changed), end);
    }

    public Rules without(int index) {
        List<Entry> changed = new ArrayList<>(entries);
        changed.remove(index);
        return new Rules(List.copyOf(changed), end);
    }

    public Rules moved(int from, int to) {
        List<Entry> changed = new ArrayList<>(entries);
        changed.add(to, changed.remove(from));
        return new Rules(List.copyOf(changed), end);
    }

    public void write(Path file) {
        StringBuilder text = new StringBuilder();
        for (Entry entry : entries) {
            entry.comments().forEach(c -> text.append(c).append('\n'));
            text.append(entry.rule()).append('\n');
        }
        end.forEach(c -> text.append(c).append('\n'));
        try {
            SafeFiles.write(file, text.toString());
        } catch (IOException e) {
            throw new Failure("cannot write " + file + ": " + e.getMessage());
        }
    }
}
