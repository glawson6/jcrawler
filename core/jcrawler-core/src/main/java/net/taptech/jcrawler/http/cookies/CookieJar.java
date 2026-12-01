package net.taptech.jcrawler.http.cookies;

import java.net.URI;
import java.util.List;
import java.util.Map;

/**
 * RFC 6265 cookie jar. Thread-safe. JSON form matches tough-cookie's serialization so that session
 * state is interchangeable with Crawlee.
 */
public interface CookieJar {

    /** Cookies applicable to {@code url}, ordered by path length (longest first) then creation. */
    List<Cookie> getCookies(URI url);

    /** {@code "a=1; b=2"} for {@code url}; empty string when none. */
    String getCookieString(URI url);

    /** Parses a {@code Set-Cookie} header value received from {@code url}; invalid cookies are ignored. */
    void setCookie(String setCookieHeader, URI url);

    /** Stores a cookie against {@code url} (domain/path defaults derived from the url when absent). */
    void setCookie(Cookie cookie, URI url);

    /** Stores a fully specified cookie as-is. */
    void putCookie(Cookie cookie);

    List<Cookie> allCookies();

    void removeExpired();

    void clear();

    CookieJar copy();

    /** tough-cookie compatible JSON object (as a map). */
    Map<String, Object> toJson();
}
