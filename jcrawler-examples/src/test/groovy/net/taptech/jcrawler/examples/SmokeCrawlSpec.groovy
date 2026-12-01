package net.taptech.jcrawler.examples

import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions
import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.core.CrawlerScope
import net.taptech.jcrawler.jsoup.JsoupCrawler
import net.taptech.jcrawler.storage.Dataset
import net.taptech.jcrawler.storage.StorageIdentifier
import spock.lang.Requires
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration

/** The Java twin of Crawlee's test/e2e/cheerio-default: crawls the real crawlee.dev. Enabled with -Psmoke-tests. */
@Requires({ System.getProperty('jcrawler.smokeTests') == 'true' })
@Timeout(300)
class SmokeCrawlSpec extends Specification {

    def "crawls crawlee.dev over HTTP and stores at least 10 items with url and title"() {
        given:
        CrawlerScope scope = CrawlerScope.builder().name("smoke")
                .configuration(Configuration.builder().persistStorage(false).persistStateInterval(Duration.ofHours(1)).build()).build()
        def crawler = new JsoupCrawler(JsoupCrawler.optionsBuilder().scope(scope).maxRequestsPerCrawl(10L)
                .requestHandler({ ctx ->
                    ctx.pushData([url: ctx.request().loadedUrl().orElse(ctx.request().url()), title: ctx.title()])
                    ctx.enqueueLinks(EnqueueUrlsOptions.defaults())
                }).build())

        when:
        def stats = crawler.run(["https://crawlee.dev"])
        def items = Dataset.open(scope, StorageIdentifier.defaultStorage()).getData().items()

        then:
        stats.requestsSucceeded() >= 10
        items.size() >= 10
        items.every { it.url instanceof String && it.title instanceof String && !it.title.isEmpty() }

        cleanup:
        scope.close()
    }
}
