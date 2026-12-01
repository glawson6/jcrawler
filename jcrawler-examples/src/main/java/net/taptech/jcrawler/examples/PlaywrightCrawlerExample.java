package net.taptech.jcrawler.examples;

import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions;
import net.taptech.jcrawler.basic.statistics.FinalStatistics;
import net.taptech.jcrawler.playwright.PlaywrightCrawler;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Crawls https://crawlee.dev with a headless Chromium through Playwright, reading the title from the live page and
 * following same-hostname links. Run {@code jcrawler install-browsers} once first.
 */
public final class PlaywrightCrawlerExample {

    private PlaywrightCrawlerExample() {
    }

    public static void main(String[] args) {
        String start = args.length > 0 ? args[0] : "https://crawlee.dev";
        long max = args.length > 1 ? Long.parseLong(args[1]) : 10;

        PlaywrightCrawler crawler = new PlaywrightCrawler(PlaywrightCrawler.optionsBuilder()
                .maxRequestsPerCrawl(max)
                .headless(true)
                .requestHandler(ctx -> {
                    String title = ctx.page().title();            // handlers run on the browser's worker thread
                    ctx.log().info("Title of {} is '{}'", ctx.request().loadedUrl().orElse(ctx.request().url()), title);
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("url", ctx.request().loadedUrl().orElse(ctx.request().url()));
                    item.put("title", title);
                    ctx.pushData(item);
                    ctx.enqueueLinks(EnqueueUrlsOptions.defaults());
                })
                .build());

        FinalStatistics stats = crawler.run(List.of(start));
        crawler.destroy();
        System.out.println("Crawled " + stats.requestsSucceeded() + " pages, " + stats.requestsFailed() + " failed.");
    }
}
