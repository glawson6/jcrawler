package net.taptech.jcrawler.browser.pool;

/** Pool events. Ported from {@code BROWSER_POOL_EVENTS}. */
public interface BrowserPoolListener<P> {
    default void onBrowserLaunched(BrowserController<?, P, ?, ?> controller) {
    }

    default void onBrowserRetired(BrowserController<?, P, ?, ?> controller) {
    }

    default void onPageCreated(PageLease<P> lease) {
    }

    default void onPageClosed(PageLease<P> lease) {
    }
}
