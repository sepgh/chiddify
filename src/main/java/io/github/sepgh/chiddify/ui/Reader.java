package io.github.sepgh.chiddify.ui;

import dev.tamboui.layout.Rect;
import dev.tamboui.text.CharWidth;
import java.util.ArrayList;
import java.util.List;

/** Shows lines to read: help, details, reports and long messages. */
final class Reader implements Overlay {
    private final App app;
    private final String title;
    private final List<String> lines;
    private int first;
    private int most;

    Reader(App app, String title, List<String> lines) {
        this.app = app;
        this.title = title;
        this.lines = lines;
    }

    @Override
    public void render(Canvas canvas, Rect area) {
        int width = Math.min(76, area.width() - 4) - 4;
        List<String> wrapped = new ArrayList<>();
        lines.forEach(line -> wrap(line, width, wrapped));
        Rect box = Overlay.centred(area, width + 4, wrapped.size() + 2);
        canvas.box(box, title);
        int height = box.height() - 2;
        most = Math.max(wrapped.size() - height, 0);
        first = Math.clamp(first, 0, most);
        for (int i = 0; i < height && first + i < wrapped.size(); i++) {
            canvas.text(box.x() + 2, box.y() + 1 + i, width, wrapped.get(first + i), canvas.look().plain());
        }
        if (most > 0) {
            canvas.right(box.right() - 2, box.bottom() - 1, 20, " " + (first + height) + " of " + wrapped.size() + " ",
                    canvas.look().secondary());
        }
    }

    /** Breaks at spaces, and continues under the text that an indented line starts with. */
    static void wrap(String line, int width, List<String> to) {
        String rest = line;
        String indent = " ".repeat(Math.min(line.length() - line.stripLeading().length(), width / 2));
        while (CharWidth.of(rest) > width) {
            String head = CharWidth.substringByWidth(rest, width);
            int space = head.lastIndexOf(' ');
            int end = space > indent.length() ? space : Math.max(head.length(), 1);
            to.add(rest.substring(0, end));
            rest = indent + rest.substring(end).stripLeading();
        }
        to.add(rest);
    }

    @Override
    public void key(String key) {
        switch (key) {
            case "Up", "k" -> first--;
            case "Down", "j" -> first++;
            case "PageUp" -> first -= 10;
            case "PageDown", "Space" -> first += 10;
            case "Home", "g" -> first = 0;
            case "End", "G" -> first = most;
            case "Esc", "Enter", "q", "?" -> app.close();
            default -> { }
        }
    }

    @Override
    public void scroll(int by) {
        first += by;
    }

    @Override
    public String hints() {
        return "↑↓ scroll · Esc close";
    }
}
