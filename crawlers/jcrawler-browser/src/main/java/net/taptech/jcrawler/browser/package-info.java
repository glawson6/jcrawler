/**
 * The generic browser crawler: opens a page from a {@link net.taptech.jcrawler.browser.pool.BrowserPool}, navigates,
 * applies the status/blocking checks and runs the handler on the browser's worker thread. The Playwright module
 * supplies the concrete plugin and navigation.
 *
 * <p>Ported from packages/browser-crawler/src/internals/browser-crawler.ts.
 */
package net.taptech.jcrawler.browser;
