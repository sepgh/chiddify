package io.github.sepgh.chiddify.update;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.json.Json;
import io.github.sepgh.chiddify.json.JsonException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * One release, as its signed description says.
 *
 * @param size of the package of this kind, like the checksum
 * @param json the signed text
 * @param signature its Ed25519 signature
 */
public record Release(String version, String date, String core, String notes, long size, String sha256, PackageKind kind,
        byte[] json, byte[] signature) {
    private static final long FORMAT = 1;
    private static final long LARGEST = 500_000_000;

    public static final String JSON = "release.json";
    public static final String SIGNATURE = "release.json.sig";

    public static Release verified(byte[] json, byte[] signature, List<String> keys, PackageKind kind) {
        if (keys.stream().noneMatch(key -> signs(key, json, signature))) {
            throw new Failure("the release is not signed by chiddify's owner, so it is not used");
        }
        return read(json, signature, kind);
    }

    /** Reads a description that was verified before, and that only root could change since. */
    static Release read(byte[] json, byte[] signature, PackageKind kind) {
        try {
            Map<String, Object> fields = Json.parseObject(new String(json, StandardCharsets.UTF_8));
            if (Json.number(fields, "format", 0) != FORMAT) {
                throw new Failure("the newest release needs another way to update; install it by hand once");
            }
            // Version 0.2.0 and older read the Debian package's fields here, so they stay where they are.
            Map<String, Object> file = kind == PackageKind.DEB ? fields : Json.asMap(fields.get("rpm"));
            if (file == null) {
                throw new Failure("the release has no package for this system");
            }
            Release release = new Release(Json.string(fields, "version", ""), Json.string(fields, "date", ""),
                    Json.string(fields, "core", ""), Json.string(fields, "notes", ""), Json.number(file, "size", 0),
                    Json.string(file, "sha256", ""), kind, json, signature);
            if (!"chiddify".equals(Json.string(fields, "name", "")) || !isVersion(release.version)
                    || !release.sha256.matches("[0-9a-f]{64}") || release.size <= 0 || release.size > LARGEST) {
                throw new Failure("the description of the release is not complete");
            }
            return release;
        } catch (JsonException e) {
            throw new Failure("the description of the release is damaged");
        }
    }

    static boolean isVersion(String text) {
        return text.matches("\\d{1,6}(\\.\\d{1,6}){2}");
    }

    public String packageName() {
        return kind.file(version);
    }

    private static boolean signs(String key, byte[] text, byte[] signature) {
        try {
            PublicKey decoded = KeyFactory.getInstance("Ed25519")
                    .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(key)));
            Signature check = Signature.getInstance("Ed25519");
            check.initVerify(decoded);
            check.update(text);
            return check.verify(signature);
        } catch (java.security.SignatureException e) {
            return false;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
