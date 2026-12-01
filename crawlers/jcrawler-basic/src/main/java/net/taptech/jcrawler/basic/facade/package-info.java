/**
 * A small, Spring-free facade over the crawlers: describe a crawl as data ({@link net.taptech.jcrawler.basic.facade.CrawlRequest}),
 * run it ({@link net.taptech.jcrawler.basic.facade.Crawl}) and get the items back
 * ({@link net.taptech.jcrawler.basic.facade.CrawlResult}). The CLI, the Spring Boot starter and (later) JaiClaw tools
 * are built on it; crawler modules contribute {@link net.taptech.jcrawler.basic.facade.CrawlRunner}s through
 * {@code META-INF/services}.
 */
package net.taptech.jcrawler.basic.facade;
