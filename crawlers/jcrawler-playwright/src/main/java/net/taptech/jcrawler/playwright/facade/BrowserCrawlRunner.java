package net.taptech.jcrawler.playwright.facade;

import com.microsoft.playwright.Page;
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
import net.taptech.jcrawler.playwright.PlaywrightCrawler;
import net.taptech.jcrawler.playwright.PlaywrightCrawlerOptions;
import net.taptech.jcrawler.playwright.PlaywrightCrawlingContext;
import net.taptech.jcrawler.proxy.ProxyConfiguration;
import net.taptech.jcrawler.request.RequestQueue;
import net.taptech.jcrawler.request.RequestSource;
import net.taptech.jcrawler.storage.Dataset;
import net.taptech.jcrawler.storage.StorageIdentifier;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Runs {@link CrawlMode#BROWSER} crawls with the {@link PlaywrightCrawler}: every rendered page becomes one dataset
 * item with the requested {@link CrawlField}s, links are followed per the request's strategy and globs.
 */
public final class BrowserCrawlRunner implements CrawlRunner {

    @Override
    public boolean supports(CrawlMode mode) {
        return mode == CrawlMode.BROWSER;
    }

    @Override
    public CrawlResult run(CrawlRequest request, CrawlerScope scope) {
        Map<String, AtomicLong> skipped = new ConcurrentHashMap<>();
        List<String> errors = new CopyOnWriteArrayList<>();
        StorageIdentifier dataset = request.datasetName().<StorageIdentifier>map(StorageIdentifier::name).orElse(StorageIdentifier.defaultStorage());
        PlaywrightCrawler crawler = new PlaywrightCrawler(configure(request, scope, skipped, errors, dataset).build());
        FinalStatistics stats;
        try {
            stats = crawler.run(request.startUrls().stream().map(RequestSource::of).toList(), EnqueueUrlsOptions.defaults());
        } finally {
            crawler.destroy();
        }
        Dataset ds = Dataset.open(scope, dataset);
        List<Map<String, Object>> items = ds.getData().items();
        Map<String, Long> skippedCounts = new LinkedHashMap<>();
        skipped.forEach((k, v) -> skippedCounts.put(k, v.get()));
        Optional<String> queueId = Optional.empty();
        try {
            queueId = Optional.of(crawler.getRequestManager()).filter(m -> m instanceof RequestQueue).map(m -> ((RequestQueue) m).getInfo().id());
        } catch (RuntimeException ignored) {
            // the queue may already be torn down
        }
        return new CrawlResult(items, stats, skippedCounts, errors, Optional.of(ds.getInfo().id()), queueId);
    }

    public static PlaywrightCrawlerOptions.Builder configure(CrawlRequest request, CrawlerScope scope, Map<String, AtomicLong> skipped,
                                                            List<String> errors, StorageIdentifier dataset) {
        PlaywrightCrawlerOptions.Builder b = PlaywrightCrawler.optionsBuilder().scope(scope).headless(request.headless());
        request.httpEngine().ifPresent(engine -> b.basic().httpClient(HttpClientEngine.create(engine)));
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
            boolean followLinks = request.maxDepth().map(d -> d > 0).orElse(true);
            if (followLinks) {
                ctx.enqueueLinks(enqueueOptions);
            }
        });
        return b;
    }

    /** Reads the fields straight from the live page (runs on the browser thread, as handlers do). */
    static Map<String, Object> extractItem(PlaywrightCrawlingContext ctx, CrawlRequest request) throws Exception {
        Page page = ctx.page();
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("url", ctx.request().loadedUrl().orElse(ctx.request().url()));
        for (CrawlField field : request.fields()) {
            switch (field) {
                case TITLE -> item.put("title", ctx.onBrowserThread(page::title));
                case TEXT -> item.put("text", ctx.onBrowserThread(() -> page.innerText("body")));
                case LINKS -> item.put("links", ctx.extractLinks());
                case HTML -> item.put("html", ctx.onBrowserThread(page::content));
                case SELECTED -> request.selector().ifPresent(selector ->
                        item.put("selected", uncheckedOnBrowserThread(ctx, () -> page.locator(selector).allInnerTexts())));
            }
        }
        return item;
    }

    private static <T> T uncheckedOnBrowserThread(PlaywrightCrawlingContext ctx, java.util.concurrent.Callable<T> body) {
        try {
            return ctx.onBrowserThread(body);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
