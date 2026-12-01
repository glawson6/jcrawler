package net.taptech.jcrawler.examples;

import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions;
import net.taptech.jcrawler.basic.statistics.FinalStatistics;
import net.taptech.jcrawler.jsoup.JsoupCrawler;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Crawls https://crawlee.dev with the jsoup crawler, following same-hostname links and saving title and URL of
 * every page to the default dataset. The Java twin of Crawlee's cheerio quick start.
 */
public final class JsoupCrawlerExample {

    private JsoupCrawlerExample() {
    }

    public static void main(String[] args) {
        String start = args.length > 0 ? args[0] : "https://crawlee.dev";
        long max = args.length > 1 ? Long.parseLong(args[1]) : 10;

        JsoupCrawler crawler = new JsoupCrawler(JsoupCrawler.optionsBuilder()
                .maxRequestsPerCrawl(max)
                .requestHandler(ctx -> {
                    String title = ctx.title();
                    ctx.log().info("Title of {} is '{}'", ctx.request().loadedUrl().orElse(ctx.request().url()), title);
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("url", ctx.request().loadedUrl().orElse(ctx.request().url()));
                    item.put("title", title);
                    ctx.pushData(item);
                    ctx.enqueueLinks(EnqueueUrlsOptions.defaults());
                })
                .build());

        FinalStatistics stats = crawler.run(List.of(start));
        System.out.println("Crawled " + stats.requestsSucceeded() + " pages, " + stats.requestsFailed() + " failed.");
    }
}
