/**
 * The adaptive crawler: runs the request handler over plain HTTP (jsoup) when a page is predicted to render
 * statically, verifies predictions with occasional browser runs and learns from the comparison.
 *
 * <p>Ported from packages/playwright-crawler/src/internals/adaptive-playwright-crawler.ts and
 * utils/rendering-type-prediction.ts.
 */
package net.taptech.jcrawler.playwright.adaptive;
