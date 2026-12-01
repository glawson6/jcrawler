package net.taptech.jcrawler.browser.pool;

import net.taptech.jcrawler.http.cookies.BrowserCookie;

import java.util.List;

/** The state transferred into and out of a page: its cookies. Ported from {@code PageState} in packages/types. */
public record BrowserCookies(List<BrowserCookie> cookies) {
    public BrowserCookies {
        cookies = cookies == null ? List.of() : List.copyOf(cookies);
    }

    public static BrowserCookies empty() {
        return new BrowserCookies(List.of());
    }
}
