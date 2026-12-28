package io.github.sepgh.chiddify.ui;

import dev.tamboui.layout.Rect;
import dev.tamboui.style.Color;
import dev.tamboui.style.Style;
import java.util.List;

/** Shows a QR code for a phone. */
record QrCode(App app, String name, List<String> lines) implements Overlay {
    /** Always black on white: some phones do not read the other way round, and the theme's colours may be too close. */
    private static final Style DOTS = Style.EMPTY.fg(Color.rgb(255, 255, 255)).bg(Color.rgb(0, 0, 0));

    @Override
    public void render(Canvas canvas, Rect area) {
        int width = lines.getFirst().length();
        if (width + 2 > area.width() || lines.size() + 2 > area.height()) {
            Rect box = Overlay.centred(area, 60, 5);
            canvas.box(box, "QR code");
            canvas.text(box.x() + 2, box.y() + 1, box.width() - 4, "This window is too small for the code.", canvas.look().plain());
            canvas.text(box.x() + 2, box.y() + 2, box.width() - 4, "It needs " + (width + 4) + " columns and " + (lines.size() + 7)
                    + " lines. y copies the link.", canvas.look().secondary());
            return;
        }
        Rect box = new Rect(area.x() + (area.width() - width - 2) / 2, area.y() + (area.height() - lines.size() - 2) / 2,
                width + 2, lines.size() + 2);
        canvas.box(box, Canvas.cut(name, width - 6));
        for (int i = 0; i < lines.size(); i++) {
            canvas.exact(box.x() + 1, box.y() + 1 + i, lines.get(i), DOTS);
        }
    }

    @Override
    public void key(String key) {
        if (List.of("Esc", "Enter", "q", "Q", "Space").contains(key)) {
            app.close();
        }
    }

    @Override
    public String hints() {
        return "Esc close · It works like a password";
    }
}
