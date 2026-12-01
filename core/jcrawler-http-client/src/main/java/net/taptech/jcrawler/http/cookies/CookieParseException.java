package net.taptech.jcrawler.http.cookies;

import net.taptech.jcrawler.errors.JCrawlerException;

import java.util.List;

/**
 * Thrown when a {@code Set-Cookie} header cannot be parsed.
 *
 * <p>Ported from packages/basic-crawler/src/internals/session-pool/errors.ts ({@code CookieParseError}).
 */
public class CookieParseException extends JCrawlerException {

    private final List<String> cookieHeaders;

    public CookieParseException(List<String> cookieHeaders) {
        super("Could not parse cookie header(s): " + cookieHeaders);
        this.cookieHeaders = List.copyOf(cookieHeaders);
    }

    public List<String> cookieHeaders() {
        return cookieHeaders;
    }
}
