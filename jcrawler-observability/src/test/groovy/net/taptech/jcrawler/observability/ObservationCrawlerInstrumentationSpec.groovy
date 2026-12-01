package net.taptech.jcrawler.observability

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.micrometer.observation.tck.TestObservationRegistry
import io.micrometer.observation.tck.TestObservationRegistryAssert
import net.taptech.jcrawler.basic.crawler.BasicCrawler
import net.taptech.jcrawler.basic.crawler.BasicCrawlerOptions
import net.taptech.jcrawler.basic.crawler.CrawlingContext
import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.core.CrawlerScope
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration

@Timeout(60)
class ObservationCrawlerInstrumentationSpec extends Specification {

    CrawlerScope scope = CrawlerScope.builder().name("otel-spec")
            .configuration(Configuration.builder().persistStorage(false).persistStateInterval(Duration.ofHours(1)).build()).build()

    def cleanup() { scope.close() }

    def "a crawl emits Crawlee's observations and errors are recorded"() {
        given:
        TestObservationRegistry registry = TestObservationRegistry.create()
        def crawler = BasicCrawler.create(BasicCrawlerOptions.<CrawlingContext> builder().scope(scope).maxRequestRetries(1)
                .statusMessageLoggingInterval(Duration.ofHours(1))
                .instrumentation(new ObservationCrawlerInstrumentation(registry))
                .requestHandler({ ctx -> if (ctx.request().url().endsWith("/fail")) throw new IllegalStateException("boom") })
                .build())

        when:
        crawler.run(["https://example.com/ok", "https://example.com/fail"])

        then:
        TestObservationRegistryAssert.assertThat(registry).hasObservationWithNameEqualTo("crawlee.crawler.run")
        TestObservationRegistryAssert.assertThat(registry).hasObservationWithNameEqualTo("crawlee.crawler.handleRequest")
        TestObservationRegistryAssert.assertThat(registry).hasObservationWithNameEqualTo("crawlee.crawler.runRequestHandler")
        TestObservationRegistryAssert.assertThat(registry).hasObservationWithNameEqualTo("crawlee.crawler.requestFunctionErrorHandler")
        TestObservationRegistryAssert.assertThat(registry).hasObservationWithNameEqualTo("crawlee.crawler.handleFailedRequestHandler")
        TestObservationRegistryAssert.assertThat(registry).hasObservationWithNameEqualTo("crawlee.crawler.runRequestHandler")
                .that().hasHighCardinalityKeyValueWithKey("url.full")
        TestObservationRegistryAssert.assertThat(registry).hasNumberOfObservationsWithNameEqualTo("crawlee.crawler.runRequestHandler", 3)
        registry.getContexts().findAll { it.context.name == "crawlee.crawler.runRequestHandler" && it.context.error != null }.size() == 2
    }

    def "the meter binder registers statistics gauges"() {
        given:
        SimpleMeterRegistry meters = new SimpleMeterRegistry()
        def crawler = BasicCrawler.create(BasicCrawlerOptions.<CrawlingContext> builder().scope(scope).statusMessageLoggingInterval(Duration.ofHours(1))
                .requestHandler({ ctx -> }).build())
        new StatisticsMeterBinder(crawler.statistics()).bindTo(meters)

        when:
        crawler.run(["https://example.com/a", "https://example.com/b"])

        then:
        meters.get("crawlee.requests.succeeded").gauge().value() == 2d
        meters.get("crawlee.requests.failed").gauge().value() == 0d
        meters.get("crawlee.crawler.runtime").gauge().value() >= 0d
    }
}
