package net.taptech.jcrawler.http.cookies;

import java.util.Optional;

/**
 * Cookie shape used by browser automation APIs (Playwright): {@code expires} is Unix time in seconds,
 * a leading dot on {@code domain} marks a non-host-only cookie.
 *
 * <p>Ported from packages/types/src/session.ts ({@code Cookie}).
 */
public record BrowserCookie(
        String name,
        String value,
        Optional<String> domain,
        Optional<String> path,
        Optional<Double> expires,
        boolean httpOnly,
        boolean secure,
        Optional<String> sameSite) {

    public BrowserCookie {
        domain = domain == null ? Optional.empty() : domain;
        path = path == null ? Optional.empty() : path;
        expires = expires == null ? Optional.empty() : expires;
        sameSite = sameSite == null ? Optional.empty() : sameSite;
    }
}
