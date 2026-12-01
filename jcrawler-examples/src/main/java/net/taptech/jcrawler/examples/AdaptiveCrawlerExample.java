package net.taptech.jcrawler.examples;

import net.taptech.jcrawler.basic.statistics.FinalStatistics;
import net.taptech.jcrawler.playwright.adaptive.AdaptivePlaywrightCrawler;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Crawls https://crawlee.dev adaptively: pages predicted to render statically are fetched over plain HTTP, the rest
 * in a browser, and occasional detection runs compare both to keep learning. The same handler serves both paths.
 */
public final class AdaptiveCrawlerExample {

    private AdaptiveCrawlerExample() {
    }

    public static void main(String[] args) {
        String start = args.length > 0 ? args[0] : "https://crawlee.dev";
        long max = args.length > 1 ? Long.parseLong(args[1]) : 20;

        AdaptivePlaywrightCrawler crawler = new AdaptivePlaywrightCrawler(AdaptivePlaywrightCrawler.optionsBuilder()
                .maxRequestsPerCrawl(max)
                .renderingTypeDetectionRatio(0.2)
                .requestHandler(ctx -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("url", ctx.request().loadedUrl().orElse(ctx.request().url()));
                    item.put("title", ctx.parseWithJsoup().title());
                    item.put("renderedInBrowser", ctx.isBrowserAttempt());
                    ctx.pushData(item);
                    ctx.enqueueLinks();
                })
                .build());

        FinalStatistics stats = crawler.run(List.of(start));
        Map<String, Object> ext = crawler.statistics().state().extension;
        crawler.destroy();
        System.out.println("Crawled " + stats.requestsSucceeded() + " pages; HTTP-only runs: " + ext.get(AdaptivePlaywrightCrawler.HTTP_ONLY_RUNS)
                + ", browser runs: " + ext.get(AdaptivePlaywrightCrawler.BROWSER_RUNS) + ", mispredictions: " + ext.get(AdaptivePlaywrightCrawler.MISPREDICTIONS));
    }
}
