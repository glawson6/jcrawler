package net.taptech.jcrawler.examples;

import net.taptech.jcrawler.basic.facade.Crawl;
import net.taptech.jcrawler.basic.facade.CrawlRequest;
import net.taptech.jcrawler.basic.facade.CrawlResult;
import net.taptech.jcrawler.http.client.HttpClientEngine;
import net.taptech.jcrawler.jsoup.JsoupCrawler;

import java.util.List;
import java.util.Map;

/**
 * Selecting the optional reactor-netty + BoringSSL engine (Chrome-shaped TLS handshake): by name through the facade,
 * or as an HttpClient instance on any crawler. Requires jcrawler-http-reactor-netty on the class path.
 */
public final class NettyEngineExample {

    private NettyEngineExample() {
    }

    public static void main(String[] args) {
        CrawlResult result = Crawl.of(CrawlRequest.builder("https://crawlee.dev").maxRequests(5L).httpEngine("netty").build()).run();
        System.out.println(result.items().size() + " items via " + HttpClientEngine.available().stream().map(HttpClientEngine::name).toList());

        JsoupCrawler crawler = new JsoupCrawler(JsoupCrawler.optionsBuilder()
                .httpClient(HttpClientEngine.create("netty"))
                .maxRequestsPerCrawl(5L)
                .requestHandler(ctx -> ctx.pushData(Map.of("url", ctx.request().url(), "title", ctx.title())))
                .build());
        crawler.run(List.of("https://crawlee.dev"));
    }
}
