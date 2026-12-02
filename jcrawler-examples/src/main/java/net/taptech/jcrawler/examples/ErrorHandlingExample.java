package net.taptech.jcrawler.examples;

import net.taptech.jcrawler.basic.errors.RetryRequestException;
import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.errors.CriticalException;
import net.taptech.jcrawler.errors.NonRetryableException;
import net.taptech.jcrawler.jsoup.JsoupCrawler;
import net.taptech.jcrawler.request.RequestList;
import net.taptech.jcrawler.request.RequestSource;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * The retry tree from inside a handler: retry on demand, fail fast, abort the crawl, skip without failing, extend
 * the time budget, and observe failures in errorHandler and failedRequestHandler.
 */
public final class ErrorHandlingExample {

    private ErrorHandlingExample() {
    }

    public static void main(String[] args) {
        try (CrawlerScope scope = CrawlerScope.builder().name("errors-example").build()) {
            RequestList list = RequestList.open(scope, "seed", List.of(
                    RequestSource.of("https://crawlee.dev"),
                    RequestSource.of("https://crawlee.dev/js/docs/guides")));

            JsoupCrawler crawler = new JsoupCrawler(JsoupCrawler.optionsBuilder()
                    .scope(scope)
                    .requestList(list)                         // RequestList + the default queue form a tandem
                    .maxRequestRetries(2)
                    .requestHandlerTimeout(Duration.ofSeconds(30))
                    .requestHandler(ctx -> {
                        String title = ctx.title();
                        if (title.isBlank()) {
                            throw new RetryRequestException("empty page, retry regardless of the retry count");
                        }
                        if (ctx.response().status() == 410) {
                            throw new NonRetryableException("gone for good");          // fails immediately
                        }
                        if (title.contains("maintenance")) {
                            throw new CriticalException("site is down, stop the whole crawl");
                        }
                        if (ctx.request().url().endsWith("/guides")) {
                            ctx.skipRequest("already scraped");                          // settled, not failed, writes rolled back
                            return;
                        }
                        ctx.extendTimeout(Duration.ofSeconds(60));                     // long page: extend the budgets
                        ctx.checkCancelled();                                            // cooperative cancellation point
                        ctx.pushData(Map.of("url", ctx.request().url(), "title", title));
                    })
                    .errorHandler((ctx, error) -> ctx.log().warn("retrying {} after {}", ctx.request().url(), error.toString()))
                    .failedRequestHandler((ctx, error) -> ctx.log().error("giving up on {}: {}", ctx.request().url(), error.getMessage()))
                    .onSkippedRequest(skipped -> System.err.println("skipped " + skipped.url() + " (" + skipped.reason() + ")"))
                    .build());
            crawler.run();
        }
    }
}
