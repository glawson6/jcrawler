package net.taptech.jcrawler.http.crawler;

/**
 * A pre- or post-navigation hook. Pre-navigation hooks receive the HTTP context before the request is sent (its
 * response accessors throw); post-navigation hooks may replace the response with {@link HttpCrawlingContext#setResponse}.
 *
 * <p>Ported from packages/http-crawler/src/internals/http-crawler.ts ({@code InternalHttpHook}).
 */
@FunctionalInterface
public interface NavigationHook<C extends HttpCrawlingContext> {
    void run(C context) throws Exception;
}
