package io.github.sepgh.chiddify.share;

import io.nayuki.qrcodegen.QrCode;
import io.nayuki.qrcodegen.DataTooLongException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** A QR code as lines of text. Each character shows two dots, one above the other. */
public final class Qr {
    /** Light dots around the code, which readers need. The standard wants 4; every phone is happy with 2. */
    private static final int MARGIN = 2;

    private Qr() {}

    /**
     * The characters are for light on dark: a light dot is painted, a dark one is not.
     *
     * @return empty when the text is too long
     */
    public static Optional<List<String>> lines(String text) {
        QrCode code;
        try {
            code = QrCode.encodeText(text, QrCode.Ecc.LOW);
        } catch (DataTooLongException e) {
            return Optional.empty();
        }
        List<String> lines = new ArrayList<>();
        for (int y = -MARGIN; y < code.size + MARGIN; y += 2) {
            StringBuilder line = new StringBuilder();
            for (int x = -MARGIN; x < code.size + MARGIN; x++) {
                boolean top = !code.getModule(x, y);
                // Below the last row there is nothing, not even the margin.
                boolean bottom = y + 1 < code.size + MARGIN && !code.getModule(x, y + 1);
                line.append(top && bottom ? '█' : top ? '▀' : bottom ? '▄' : ' ');
            }
            lines.add(line.toString());
        }
        return Optional.of(lines);
    }
}
