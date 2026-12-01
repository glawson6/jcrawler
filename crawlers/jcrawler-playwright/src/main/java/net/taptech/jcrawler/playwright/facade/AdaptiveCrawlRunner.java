package net.taptech.jcrawler.playwright.facade;

import net.taptech.jcrawler.basic.crawler.SkippedRequestCallback;
import net.taptech.jcrawler.basic.facade.CrawlField;
import net.taptech.jcrawler.basic.facade.CrawlMode;
import net.taptech.jcrawler.basic.facade.CrawlRequest;
import net.taptech.jcrawler.basic.facade.CrawlResult;
import net.taptech.jcrawler.basic.facade.CrawlRunner;
import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions;
import net.taptech.jcrawler.basic.statistics.FinalStatistics;
import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.http.client.HttpClientEngine;
import net.taptech.jcrawler.playwright.PlaywrightLaunchOptions;
import net.taptech.jcrawler.playwright.adaptive.AdaptivePlaywrightCrawler;
import net.taptech.jcrawler.playwright.adaptive.AdaptivePlaywrightCrawlerOptions;
import net.taptech.jcrawler.playwright.adaptive.AdaptivePlaywrightCrawlingContext;
import net.taptech.jcrawler.proxy.ProxyConfiguration;
import net.taptech.jcrawler.request.RequestSource;
import net.taptech.jcrawler.storage.Dataset;
import net.taptech.jcrawler.storage.StorageIdentifier;
import net.taptech.jcrawler.utils.html.HtmlText;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/** Runs {@link CrawlMode#ADAPTIVE} crawls with the {@link AdaptivePlaywrightCrawler}; items are extracted from the jsoup snapshot. */
public final class AdaptiveCrawlRunner implements CrawlRunner {

    @Override
    public boolean supports(CrawlMode mode) {
        return mode == CrawlMode.ADAPTIVE;
    }

    @Override
    public CrawlResult run(CrawlRequest request, CrawlerScope scope) {
        Map<String, AtomicLong> skipped = new ConcurrentHashMap<>();
        List<String> errors = new CopyOnWriteArrayList<>();
        StorageIdentifier dataset = request.datasetName().<StorageIdentifier>map(StorageIdentifier::name).orElse(StorageIdentifier.defaultStorage());
        AdaptivePlaywrightCrawlerOptions.Builder b = AdaptivePlaywrightCrawler.optionsBuilder().scope(scope)
                .launchContext(PlaywrightLaunchOptions.builder().headless(request.headless()).build());
        request.httpEngine().ifPresent(engine -> b.httpClient(HttpClientEngine.create(engine)));
        request.maxRequests().ifPresent(b::maxRequestsPerCrawl);
        request.maxDepth().ifPresent(b::maxCrawlDepth);
        request.concurrency().ifPresent(b::maxConcurrency);
        request.timeout().ifPresent(t -> b.navigationTimeout(t).requestHandlerTimeout(t));
        b.respectRobotsTxtFile(request.respectRobots());
        if (!request.proxyUrls().isEmpty()) {
            b.proxyConfiguration(ProxyConfiguration.of(request.proxyUrls()));
        }
        b.onSkippedRequest((SkippedRequestCallback.SkippedRequest s) -> skipped.computeIfAbsent(s.reason().value(), k -> new AtomicLong()).incrementAndGet());
        b.failedRequestHandler((ctx, error) -> errors.add(ctx.request().url() + ": " + error.getMessage()));
        EnqueueUrlsOptions.Builder enqueue = EnqueueUrlsOptions.builder().strategy(request.strategy());
        if (!request.includeGlobs().isEmpty()) {
            enqueue.includeGlobs(request.includeGlobs().toArray(String[]::new));
        }
        if (!request.excludeGlobs().isEmpty()) {
            enqueue.excludeGlobs(request.excludeGlobs().toArray(String[]::new));
        }
        EnqueueUrlsOptions enqueueOptions = enqueue.build();
        b.requestHandler(ctx -> {
            ctx.pushData(List.of(extractItem(ctx, request)), dataset);
            if (request.maxDepth().map(d -> d > 0).orElse(true)) {
                ctx.enqueueLinks(enqueueOptions);
            }
        });
        AdaptivePlaywrightCrawler crawler = new AdaptivePlaywrightCrawler(b.build());
        FinalStatistics stats;
        try {
            stats = crawler.run(request.startUrls().stream().map(RequestSource::of).toList(), EnqueueUrlsOptions.defaults());
        } finally {
            crawler.destroy();
        }
        Dataset ds = Dataset.open(scope, dataset);
        Map<String, Long> skippedCounts = new LinkedHashMap<>();
        skipped.forEach((k, v) -> skippedCounts.put(k, v.get()));
        return new CrawlResult(ds.getData().items(), stats, skippedCounts, errors, Optional.of(ds.getInfo().id()), Optional.empty());
    }

    static Map<String, Object> extractItem(AdaptivePlaywrightCrawlingContext ctx, CrawlRequest request) {
        Document doc = ctx.parseWithJsoup();
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("url", ctx.request().loadedUrl().orElse(ctx.request().url()));
        for (CrawlField field : request.fields()) {
            switch (field) {
                case TITLE -> item.put("title", doc.title());
                case TEXT -> item.put("text", HtmlText.htmlToText(doc));
                case LINKS -> item.put("links", ctx.extractLinks());
                case HTML -> item.put("html", doc.outerHtml());
                case SELECTED -> request.selector().ifPresent(selector -> item.put("selected", doc.select(selector).stream().map(Element::text).toList()));
            }
        }
        return item;
    }
}
