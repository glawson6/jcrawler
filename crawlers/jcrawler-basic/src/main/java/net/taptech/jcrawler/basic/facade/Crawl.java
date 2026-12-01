package net.taptech.jcrawler.basic.facade;

import net.taptech.jcrawler.core.CrawlerScope;

import java.util.concurrent.CompletableFuture;

/**
 * Entry point for one-off crawls: {@code Crawl.of(request).run()}.
 */
public final class Crawl {

    private final CrawlRequest request;
    private CrawlerScope scope;

    private Crawl(CrawlRequest request) {
        this.request = request;
    }

    public static Crawl of(CrawlRequest request) {
        return new Crawl(request);
    }

    public static Crawl of(String... startUrls) {
        return new Crawl(CrawlRequest.builder(startUrls).build());
    }

    /** The scope to run in; defaults to {@link CrawlerScope#global()}. */
    public Crawl scope(CrawlerScope scope) {
        this.scope = scope;
        return this;
    }

    public CrawlResult run() {
        return new CrawlerFactory(scope == null ? CrawlerScope.global() : scope).run(request);
    }

    public CompletableFuture<CrawlResult> runAsync() {
        return new CrawlerFactory(scope == null ? CrawlerScope.global() : scope).runAsync(request);
    }
}
