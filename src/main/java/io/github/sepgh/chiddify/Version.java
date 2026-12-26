package io.github.sepgh.chiddify;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

public final class Version {
    private static final Properties PROPERTIES = read();
    public static final String CURRENT = PROPERTIES.getProperty("version");
    /** The hiddify-core that belongs to this version. */
    public static final String CORE = PROPERTIES.getProperty("core.version");
    public static final String CORE_SHA256 = PROPERTIES.getProperty("core.program.sha256");

    private Version() {}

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
