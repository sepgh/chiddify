package io.github.sepgh.chiddify.update;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class Checksum {
    private Checksum() {}

    /** Copies everything, and returns the SHA-256 of what was copied. Fails when there is more than {@code most}. */
    public static String copy(InputStream in, OutputStream out, long most) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] part = new byte[1 << 16];
            long size = 0;
            for (int n; (n = in.read(part)) >= 0;) {
                size += n;
                if (size > most) {
                    throw new IOException("the file is larger than it should be");
                }
                digest.update(part, 0, n);
                out.write(part, 0, n);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
