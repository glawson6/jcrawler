package net.taptech.jcrawler.browser;

/**
 * A pre- or post-navigation hook of a browser crawler; runs on the browser's worker thread inside the navigation
 * window. Post-navigation hooks may replace the response with {@link BrowserCrawlingContext#setResponse}.
 */
@FunctionalInterface
public interface BrowserHook<C extends BrowserCrawlingContext<?, ?>> {
    void run(C context) throws Exception;
}
