package net.taptech.jcrawler.basic.facade;

import net.taptech.jcrawler.core.CrawlerScope;

/**
 * Executes a {@link CrawlRequest} for the {@link CrawlMode}s it supports. Implementations are discovered with
 * {@link java.util.ServiceLoader}; {@code jcrawler-jsoup} provides {@code HTTP}, {@code jcrawler-playwright}
 * provides {@code BROWSER} and {@code ADAPTIVE}.
 */
public interface CrawlRunner {

    boolean supports(CrawlMode mode);

    CrawlResult run(CrawlRequest request, CrawlerScope scope);
}
