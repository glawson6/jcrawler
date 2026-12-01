package net.taptech.jcrawler.playwright.adaptive;

import com.microsoft.playwright.Page;
import net.taptech.jcrawler.basic.crawler.CrawlingContext;
import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions;
import net.taptech.jcrawler.basic.links.ExtractLinksOptions;
import net.taptech.jcrawler.http.HttpResponse;
import net.taptech.jcrawler.request.AddRequestsBatchedResult;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * The context of {@link AdaptivePlaywrightCrawler}: the same selector helpers whether the attempt ran over HTTP or
 * in a browser. {@link #page()} is only available in browser attempts.
 *
 * <p>Ported from adaptive-playwright-crawler.ts ({@code AdaptivePlaywrightCrawlerContext}).
 */
public interface AdaptivePlaywrightCrawlingContext extends CrawlingContext {

    /** The response (for browser attempts, rebuilt from the navigation response or the rendered page). */
    HttpResponse response();

    /** The Playwright page; throws in HTTP-only attempts. */
    Page page();

    boolean isBrowserAttempt();

    Elements querySelectorAll(String selector, Optional<Duration> timeout);

    default Elements querySelectorAll(String selector) {
        return querySelectorAll(selector, Optional.empty());
    }

    Element querySelectorOne(String selector, Optional<Duration> timeout);

    default Element querySelectorOne(String selector) {
        return querySelectorOne(selector, Optional.empty());
    }

    void waitForSelector(String selector, Optional<Duration> timeout);

    default void waitForSelector(String selector) {
        waitForSelector(selector, Optional.empty());
    }

    Document parseWithJsoup(Optional<String> selector, Optional<Duration> timeout);

    default Document parseWithJsoup() {
        return parseWithJsoup(Optional.empty(), Optional.empty());
    }

    List<String> extractLinks(ExtractLinksOptions options);

    default List<String> extractLinks() {
        return extractLinks(ExtractLinksOptions.defaults());
    }

    AddRequestsBatchedResult enqueueLinks(EnqueueUrlsOptions options);

    default AddRequestsBatchedResult enqueueLinks() {
        return enqueueLinks(EnqueueUrlsOptions.defaults());
    }
}
