package io.github.sepgh.chiddify;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Properties;

public final class Version {
    private static final Properties PROPERTIES = read();
    public static final String CURRENT = PROPERTIES.getProperty("version");
    /** The hiddify-core that belongs to this version. */
    public static final String CORE = PROPERTIES.getProperty("core.version");
    public static final String CORE_SHA256 = PROPERTIES.getProperty("core.program.sha256");

    /** Where releases are, and the public keys that may sign them. */
    public static final String UPDATE_URL = PROPERTIES.getProperty("update.url");
    public static final List<String> UPDATE_KEYS =
            List.of(PROPERTIES.getProperty("update.key"), PROPERTIES.getProperty("update.spare.key"));

    private Version() {}

    /** Compares versions such as 1.2.3, as {@link java.util.Comparator} does. */
    public static int compare(String a, String b) {
        String[] left = a.split("\\.");
        String[] right = b.split("\\.");
        for (int i = 0; i < 3; i++) {
            int result = Integer.compare(Integer.parseInt(left[i]), Integer.parseInt(right[i]));
            if (result != 0) {
                return result;
            }
        }
        return 0;
    }

    private static Properties read() {
        try (InputStream in = Version.class.getResourceAsStream("/chiddify.properties")) {
            Properties properties = new Properties();
            properties.load(in);
            return properties;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
