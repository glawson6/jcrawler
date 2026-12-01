package net.taptech.jcrawler.browser.pool;

import java.util.Optional;

/**
 * Hands out pages from a set of browsers, launching, retiring and closing browsers as needed.
 *
 * <p>Ported from {@code IBrowserPool} in packages/types and packages/browser-pool/src/browser-pool.ts.
 */
public interface BrowserPool<P> extends AutoCloseable {

    PageLease<P> newPage(NewPageOptions options) throws Exception;

    /** Closes a page; a {@code SessionException} reason retires its browser. */
    void closePage(PageLease<P> lease, Optional<Throwable> error);

    BrowserCookies extractPageState(PageLease<P> lease) throws Exception;

    void injectPageState(PageLease<P> lease, BrowserCookies state) throws Exception;

    void retireBrowserByPage(PageLease<P> lease);

    void retireAllBrowsers();

    /** Closes every active browser. */
    void closeAllBrowsers();

    /** Closes all browsers and forgets them; the pool stays usable. */
    void releaseAllBrowsers();

    /** Stops the sweeps and releases all browsers. */
    void destroy();

    Optional<PageLease<P>> getPage(String id);

    void addListener(BrowserPoolListener<P> listener);

    void removeListener(BrowserPoolListener<P> listener);

    PageOps<P, ?> pageOps();

    @Override
    default void close() {
        destroy();
    }
}
