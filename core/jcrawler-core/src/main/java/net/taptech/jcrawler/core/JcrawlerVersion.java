package net.taptech.jcrawler.core;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/**
 * Exposes the jcrawler version, read from a Maven-filtered properties resource.
 */
public final class JcrawlerVersion {

    private static final String RESOURCE = "/net/taptech/jcrawler/version.properties";
    private static final String VERSION = load();

    private JcrawlerVersion() {
    }

    /** The jcrawler version, or {@code "unknown"} when the resource is missing. */
    public static String get() {
        return VERSION;
    }

    private static String load() {
        try (InputStream in = JcrawlerVersion.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                return "unknown";
            }
            Properties props = new Properties();
            props.load(in);
            return props.getProperty("version", "unknown");
        } catch (IOException e) {
            return "unknown";
        }
    }
}
