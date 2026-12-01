/**
 * Browser pool abstractions, independent of the automation library: a {@link net.taptech.jcrawler.browser.pool.BrowserPlugin}
 * launches browsers, a {@link net.taptech.jcrawler.browser.pool.BrowserController} owns one browser and its
 * {@link net.taptech.jcrawler.browser.pool.BrowserWorker} thread, and a {@link net.taptech.jcrawler.browser.pool.BrowserPool}
 * hands out {@link net.taptech.jcrawler.browser.pool.PageLease}s.
 *
 * <p>Threading: every call into the automation library happens on the browser's worker thread (Playwright for Java
 * is not thread-safe). {@code PageLease.run} hops there; a worker runs one task at a time, so browser-level
 * concurrency equals the number of open browsers.
 *
 * <p>Ported from packages/browser-pool/src.
 */
package net.taptech.jcrawler.browser.pool;
