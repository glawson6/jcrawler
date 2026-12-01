package net.taptech.jcrawler.jsoup.facade;

import net.taptech.jcrawler.basic.crawler.SkippedRequestCallback;
import net.taptech.jcrawler.basic.facade.CrawlField;
import net.taptech.jcrawler.basic.facade.CrawlMode;
import net.taptech.jcrawler.basic.facade.CrawlRequest;
import net.taptech.jcrawler.basic.facade.CrawlResult;
import net.taptech.jcrawler.basic.facade.CrawlRunner;
import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions;
import net.taptech.jcrawler.basic.statistics.FinalStatistics;
import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.http.crawler.HttpCrawlerOptions;
import net.taptech.jcrawler.http.client.HttpClientEngine;
import net.taptech.jcrawler.jsoup.JsoupCrawler;
import net.taptech.jcrawler.jsoup.JsoupCrawlingContext;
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

/**
 * Runs {@link CrawlMode#HTTP} crawls with the {@link JsoupCrawler}: every page becomes one dataset item with the
 * requested {@link CrawlField}s, and links are followed according to the request's strategy and globs.
 */
public final class HttpCrawlRunner implements CrawlRunner {

    @Override
    public boolean supports(CrawlMode mode) {
        return mode == CrawlMode.HTTP;
    }

    @Override
    public CrawlResult run(CrawlRequest request, CrawlerScope scope) {
        Map<String, AtomicLong> skipped = new ConcurrentHashMap<>();
        List<String> errors = new CopyOnWriteArrayList<>();
        StorageIdentifier dataset = request.datasetName().<StorageIdentifier>map(StorageIdentifier::name).orElse(StorageIdentifier.defaultStorage());
        JsoupCrawler crawler = new JsoupCrawler(configure(request, scope, skipped, errors, dataset).build());
        FinalStatistics stats = crawler.run(request.startUrls().stream().map(RequestSource::of).toList(), EnqueueUrlsOptions.defaults());
        Dataset ds = Dataset.open(scope, dataset);
        List<Map<String, Object>> items = ds.getData().items();
        Map<String, Long> skippedCounts = new LinkedHashMap<>();
        skipped.forEach((k, v) -> skippedCounts.put(k, v.get()));
        Optional<String> queueId = Optional.empty();
        try {
            queueId = Optional.of(crawler.getRequestManager()).filter(m -> m instanceof net.taptech.jcrawler.request.RequestQueue)
                    .map(m -> ((net.taptech.jcrawler.request.RequestQueue) m).getInfo().id());
        } catch (RuntimeException ignored) {
            // the queue may already be torn down
        }
        return new CrawlResult(items, stats, skippedCounts, errors, Optional.of(ds.getInfo().id()), queueId);
    }

    /** Exposed so the other runners (and tests) can reuse the HTTP option mapping. */
    public static HttpCrawlerOptions.Builder<JsoupCrawlingContext> configure(CrawlRequest request, CrawlerScope scope,
                                                                            Map<String, AtomicLong> skipped, List<String> errors, StorageIdentifier dataset) {
        HttpCrawlerOptions.Builder<JsoupCrawlingContext> b = JsoupCrawler.optionsBuilder().scope(scope);
        request.httpEngine().ifPresent(engine -> b.httpClient(HttpClientEngine.create(engine)));
        request.maxRequests().ifPresent(b::maxRequestsPerCrawl);
        request.maxDepth().ifPresent(b::maxCrawlDepth);
        request.concurrency().ifPresent(b::maxConcurrency);
        request.timeout().ifPresent(t -> b.navigationTimeout(t).requestHandlerTimeout(t));
        b.respectRobotsTxtFile(request.respectRobots());
        if (!request.proxyUrls().isEmpty()) {
            b.proxyConfiguration(ProxyConfiguration.of(request.proxyUrls()));
        }
        b.onSkippedRequest((SkippedRequestCallback.SkippedRequest s) ->
                skipped.computeIfAbsent(s.reason().value(), k -> new AtomicLong()).incrementAndGet());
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

    static Map<String, Object> extractItem(JsoupCrawlingContext ctx, CrawlRequest request) {
        Document doc = ctx.document();
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("url", ctx.request().loadedUrl().orElse(ctx.request().url()));
        for (CrawlField field : request.fields()) {
            switch (field) {
                case TITLE -> item.put("title", doc.title());
                case TEXT -> item.put("text", HtmlText.htmlToText(doc));
                case LINKS -> item.put("links", ctx.extractLinks());
                case HTML -> item.put("html", ctx.body());
                case SELECTED -> request.selector().ifPresent(selector ->
                        item.put("selected", doc.select(selector).stream().map(Element::text).toList()));
            }
        }
        return item;
    }
}
