package net.taptech.jcrawler.core;

import org.slf4j.Logger;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Small logging helpers: {@link #warnOnce} is the port of Crawlee's {@code log.warningOnce}.
 * The de-duplication set is process-wide and bounded by the number of distinct keys.
 */
public final class Log {

    private static final Set<String> SEEN = ConcurrentHashMap.newKeySet();

    private Log() {
    }

    public static void warnOnce(Logger logger, String message) {
        if (SEEN.add(logger.getName() + "|" + message)) {
            logger.warn(message);
        }
    }

    public static void infoOnce(Logger logger, String message) {
        if (SEEN.add(logger.getName() + "|" + message)) {
            logger.info(message);
        }
    }

    /** Test hook. */
    public static void resetOnce() {
        SEEN.clear();
    }
}
