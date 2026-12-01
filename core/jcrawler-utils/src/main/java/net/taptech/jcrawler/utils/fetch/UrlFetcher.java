package net.taptech.jcrawler.utils.fetch;

import java.io.IOException;

/**
 * Minimal HTTP fetch abstraction so that utilities (robots.txt, sitemaps) stay free of any HTTP library.
 * The crawler modules adapt their {@code HttpClient} to this interface.
 */
@FunctionalInterface
public interface UrlFetcher {

    /**
     * Fetches a URL. Redirects are expected to be followed by the implementation.
     *
     * @throws IOException on network failures or timeouts
     */
    FetchResult fetch(String url, FetchOptions options) throws IOException;
}
