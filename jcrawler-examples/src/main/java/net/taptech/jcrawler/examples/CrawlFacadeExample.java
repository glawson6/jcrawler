package net.taptech.jcrawler.examples;

import net.taptech.jcrawler.basic.facade.Crawl;
import net.taptech.jcrawler.basic.facade.CrawlField;
import net.taptech.jcrawler.basic.facade.CrawlRequest;
import net.taptech.jcrawler.basic.facade.CrawlResult;

import java.util.Set;

/** The data-driven facade the CLI and the Spring Boot starter use: describe the crawl, get the items back. */
public final class CrawlFacadeExample {

    private CrawlFacadeExample() {
    }

    public static void main(String[] args) {
        CrawlResult result = Crawl.of(CrawlRequest.builder("https://crawlee.dev")
                .maxRequests(10L)
                .fields(Set.of(CrawlField.TITLE, CrawlField.LINKS))
                .includeGlobs(java.util.List.of("https://crawlee.dev/js/**"))
                .build()).run();
        result.items().forEach(item -> System.out.println(item.get("url") + " -> " + item.get("title")));
        System.out.println(result.statistics().requestsSucceeded() + " pages, skipped " + result.skipped());
    }
}
