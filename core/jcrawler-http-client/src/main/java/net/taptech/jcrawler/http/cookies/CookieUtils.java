package net.taptech.jcrawler.http.cookies;

import net.taptech.jcrawler.core.Log;
import net.taptech.jcrawler.http.HttpResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Cookie helpers shared by crawlers and the browser module.
 *
 * <p>Ported from packages/basic-crawler/src/internals/cookie-utils.ts.
 */
public final class CookieUtils {

    private static final Logger LOG = LoggerFactory.getLogger(CookieUtils.class);

    private CookieUtils() {
    }

    /** Parses every {@code Set-Cookie} header of the response. */
    public static List<Cookie> getCookiesFromResponse(HttpResponse response) {
        List<String> headers = response.headers().all("set-cookie");
        List<Cookie> out = new ArrayList<>();
        for (String h : headers) {
            Optional<Cookie> c = CookieParser.parseSetCookie(h);
            if (c.isEmpty()) {
                throw new CookieParseException(headers);
            }
            out.add(c.get());
        }
        return out;
    }

    public static Instant getDefaultCookieExpirationDate(Duration maxAge) {
        return Instant.now().plus(maxAge);
    }

    /** Parses the fragments of a {@code Cookie} request header; malformed fragments are skipped. */
    public static List<Cookie> cookieStringToCookies(String cookieHeader) {
        List<Cookie> out = new ArrayList<>();
        if (cookieHeader == null) {
            return out;
        }
        for (String fragment : cookieHeader.split(" *; *")) {
            if (fragment.isEmpty()) {
                continue;
            }
            CookieParser.parseCookiePair(fragment).ifPresent(out::add);
        }
        return out;
    }

    /**
     * Merges cookie header strings (later wins) into a single {@code Cookie} header for {@code url}.
     * Keys are compared case-sensitively; a warning is logged once when two differ only in case.
     */
    public static String mergeCookies(URI url, List<String> sourceCookies) {
        CookieJar jar = new InMemoryCookieJar();
        for (String source : sourceCookies) {
            if (source == null || source.isEmpty()) {
                continue;
            }
            for (String fragment : source.split(" *; *")) {
                if (fragment.isEmpty()) {
                    continue;
                }
                Optional<Cookie> parsed = CookieParser.parseCookiePair(fragment);
                if (parsed.isEmpty()) {
                    LOG.warn("Skipping malformed cookie fragment: '{}'", fragment);
                    continue;
                }
                Cookie cookie = parsed.get();
                for (Cookie existing : jar.getCookies(url)) {
                    if (!cookie.key().equals(existing.key()) && cookie.key().equalsIgnoreCase(existing.key())) {
                        Log.warnOnce(LOG, "Found cookies with similar name during cookie merging: '"
                                + cookie.key() + "' and '" + existing.key() + "'");
                    }
                }
                jar.setCookie(cookie, url);
            }
        }
        return jar.getCookieString(url);
    }

    /** tough-cookie to browser cookie: expires in seconds, leading dot for non-host-only domains. */
    public static BrowserCookie toBrowserCookie(Cookie c) {
        Optional<String> domain = c.domain().map(d -> (c.hostOnly() ? "" : ".") + d);
        Optional<Double> expires = c.effectiveExpiry().map(e -> e.toEpochMilli() / 1000.0);
        return new BrowserCookie(c.key(), c.value(), domain, Optional.of(c.path()), expires, c.httpOnly(), c.secure(), c.sameSite());
    }

    /**
     * Browser cookie to tough-cookie. When the browser cookie has no expiry, {@code maxAge} (if given)
     * sets one; otherwise it is stored as a session cookie.
     */
    public static Cookie fromBrowserCookie(BrowserCookie bc, Optional<Duration> maxAge) {
        Instant now = Instant.now();
        Cookie.Builder b = Cookie.builder(bc.name(), bc.value()).creation(now).lastAccessed(now);
        if (bc.expires().isPresent() && bc.expires().get() > 0) {
            b.expires(Instant.ofEpochMilli(Math.round(bc.expires().get() * 1000)));
        } else if (maxAge.isPresent()) {
            b.expires(getDefaultCookieExpirationDate(maxAge.get()));
        }
        boolean leadingDot = bc.domain().map(d -> d.startsWith(".")).orElse(false);
        bc.domain().ifPresent(d -> b.domain(leadingDot ? d.substring(1) : d));
        b.hostOnly(!leadingDot);
        b.path(bc.path().orElse("/"));
        b.pathIsDefault(bc.path().isEmpty());
        b.secure(bc.secure());
        b.httpOnly(bc.httpOnly());
        bc.sameSite().ifPresent(s -> b.sameSite(s.toLowerCase(java.util.Locale.ROOT)));
        return b.build();
    }
}
