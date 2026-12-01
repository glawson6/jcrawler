package net.taptech.jcrawler.browser;

import net.taptech.jcrawler.basic.crawler.CrawlingContext;
import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions;
import net.taptech.jcrawler.basic.links.ExtractLinksOptions;
import net.taptech.jcrawler.browser.pool.PageLease;
import net.taptech.jcrawler.request.AddRequestsBatchedResult;

import java.util.List;
import java.util.concurrent.Callable;

/**
 * The context of a browser crawler: the page, the navigation response and link helpers.
 *
 * <p>Ported from packages/browser-crawler/src/internals/browser-crawler.ts ({@code BrowserCrawlingContext}).
 */
public interface BrowserCrawlingContext<P, R> extends CrawlingContext {

    /** The page; use it on the browser thread ({@link #onBrowserThread}), where handlers already run. */
    P page();

    PageLease<P> lease();

    /** The main-frame navigation response; throws when not available (before navigation, skipped, or null). */
    R response();

    boolean hasResponse();

    void setResponse(R response);

    /** The options the next navigation uses; available to pre-navigation hooks. */
    NavigationOptions gotoOptions();

    List<String> extractLinks(ExtractLinksOptions options);

    default List<String> extractLinks() {
        return extractLinks(ExtractLinksOptions.defaults());
    }

    AddRequestsBatchedResult enqueueLinks(EnqueueUrlsOptions options);

    default AddRequestsBatchedResult enqueueLinks() {
        return enqueueLinks(EnqueueUrlsOptions.defaults());
    }

    /** Runs {@code body} on the browser's worker thread (inline when already there). */
    default <T> T onBrowserThread(Callable<T> body) throws Exception {
        return lease().run(body);
    }
}
