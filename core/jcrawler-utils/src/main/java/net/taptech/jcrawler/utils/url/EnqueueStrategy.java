package net.taptech.jcrawler.utils.url;

import java.net.URI;
import java.util.Locale;
import java.util.Optional;

import net.taptech.jcrawler.utils.PublicSuffixList;

/**
 * The different enqueueing strategies available.
 *
 * <p>Ported from {@code packages/utils/src/internals/url.ts} ({@code EnqueueStrategy}, {@code matchesEnqueueStrategy}).
 */
public enum EnqueueStrategy {

    /** Matches any URL found. */
    ALL("all"),
    /** Matches URLs with the same hostname (scheme and port ignored). */
    SAME_HOSTNAME("same-hostname"),
    /** Matches URLs with the same registrable domain (scheme and port ignored). */
    SAME_DOMAIN("same-domain"),
    /** Matches URLs with the same scheme, hostname and port. */
    SAME_ORIGIN("same-origin");

    private final String value;

    EnqueueStrategy(String value) {
        this.value = value;
    }

    /** The Crawlee string form, e.g. {@code same-hostname}. */
    public String value() {
        return value;
    }

    public static EnqueueStrategy fromValue(String value) {
        if (value == null) {
            throw new IllegalArgumentException("Enqueue strategy must not be null");
        }
        for (EnqueueStrategy strategy : values()) {
            if (strategy.value.equalsIgnoreCase(value) || strategy.name().equalsIgnoreCase(value)) {
                return strategy;
            }
        }
        throw new IllegalArgumentException("Unknown enqueue strategy '" + value + "'.");
    }

    /**
     * Checks whether {@code target} matches {@code origin} under this strategy. The URL scheme is not
     * considered here except by {@link #SAME_ORIGIN}; use {@link Urls#filterUrl(String, String, EnqueueStrategy)}
     * for the combined scheme and strategy check.
     */
    public boolean matches(URI target, URI origin) {
        switch (this) {
            case ALL:
                return true;
            case SAME_HOSTNAME:
                return normalizeHostname(target.getHost()).equals(normalizeHostname(origin.getHost()));
            case SAME_DOMAIN: {
                Optional<String> originDomain = PublicSuffixList.bundled().registrableDomain(normalizeHostname(origin.getHost()));
                if (originDomain.isPresent()) {
                    Optional<String> targetDomain = PublicSuffixList.bundled().registrableDomain(normalizeHostname(target.getHost()));
                    return targetDomain.isPresent() && originDomain.get().equals(targetDomain.get());
                }
                // No registrable domain (an IP address or `localhost`): fall back to the same hostname.
                return SAME_HOSTNAME.matches(target, origin);
            }
            case SAME_ORIGIN:
                return schemeOf(target).equals(schemeOf(origin))
                        && normalizeHostname(target.getHost()).equals(normalizeHostname(origin.getHost()))
                        && effectivePort(target) == effectivePort(origin);
            default:
                throw new IllegalStateException("Unknown enqueue strategy " + this);
        }
    }

    private static String schemeOf(URI uri) {
        return uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
    }

    private static int effectivePort(URI uri) {
        if (uri.getPort() != -1) {
            return uri.getPort();
        }
        String scheme = schemeOf(uri);
        if ("http".equals(scheme)) {
            return 80;
        }
        if ("https".equals(scheme)) {
            return 443;
        }
        return -1;
    }

    /** Strips a trailing dot so {@code example.com.} equals {@code example.com}. */
    static String normalizeHostname(String hostname) {
        if (hostname == null) {
            return "";
        }
        String lower = hostname.toLowerCase(Locale.ROOT);
        return lower.endsWith(".") ? lower.substring(0, lower.length() - 1) : lower;
    }
}
