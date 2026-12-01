package net.taptech.jcrawler.proxy;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * Rotates proxies: either a fixed list used round-robin ({@code null} entries mean "no proxy") or a
 * function producing a URL per session.
 *
 * <p>Ported from packages/core/src/proxy-configuration.ts.
 */
public class ProxyConfiguration {

    private final List<String> proxyUrls;
    private final Function<Optional<String>, Optional<String>> newUrlFunction;
    private final AtomicInteger nextIndex = new AtomicInteger();

    private ProxyConfiguration(List<String> proxyUrls, Function<Optional<String>, Optional<String>> newUrlFunction) {
        this.proxyUrls = proxyUrls;
        this.newUrlFunction = newUrlFunction;
    }

    /** Round-robin over the given URLs; a {@code null} entry disables the proxy for that turn. */
    public static ProxyConfiguration of(List<String> proxyUrls) {
        Objects.requireNonNull(proxyUrls, "proxyUrls");
        if (proxyUrls.isEmpty()) {
            throw new IllegalArgumentException("Expected property array `proxyUrls` to not be empty");
        }
        for (String u : proxyUrls) {
            if (u != null) {
                validate(u);
            }
        }
        return new ProxyConfiguration(new ArrayList<>(proxyUrls), null);
    }

    /** Custom provider: receives the session id (if any) and returns a proxy URL or empty for no proxy. */
    public static ProxyConfiguration of(Function<Optional<String>, Optional<String>> newUrlFunction) {
        return new ProxyConfiguration(null, Objects.requireNonNull(newUrlFunction));
    }

    private static void validate(String url) {
        try {
            URI u = URI.create(url);
            if (u.getScheme() == null || u.getHost() == null) {
                throw new IllegalArgumentException();
            }
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Invalid proxy URL: " + url);
        }
    }

    public Optional<String> newUrl(Optional<String> sessionId) {
        if (newUrlFunction != null) {
            return newUrlFunction.apply(sessionId);
        }
        int i = Math.floorMod(nextIndex.getAndIncrement(), proxyUrls.size());
        return Optional.ofNullable(proxyUrls.get(i));
    }

    public Optional<ProxyInfo> newProxyInfo(Optional<String> sessionId) {
        return newUrl(sessionId).map(ProxyInfo::parse);
    }
}
