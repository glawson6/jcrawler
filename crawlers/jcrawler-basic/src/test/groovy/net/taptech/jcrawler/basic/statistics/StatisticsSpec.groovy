package net.taptech.jcrawler.basic.statistics

import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.core.CrawlerScope
import net.taptech.jcrawler.core.Json
import net.taptech.jcrawler.events.EventType
import net.taptech.jcrawler.events.PersistStateEvent
import net.taptech.jcrawler.storage.KeyValueStore
import net.taptech.jcrawler.storage.StorageIdentifier
import spock.lang.Specification

import java.time.Duration

/** Ported from test/core/crawlers/statistics.test.ts. */
class StatisticsSpec extends Specification {

    CrawlerScope scope = CrawlerScope.builder().name("stats-spec")
            .configuration(Configuration.builder().persistStorage(false).persistStateInterval(Duration.ofHours(1)).build()).build()

    def cleanup() {
        scope.close()
    }

    Statistics stats(Closure<Statistics.Options.Builder> tune = { it }) {
        Statistics.Options.Builder b = Statistics.Options.builder().logInterval(Duration.ofHours(1))
        tune.call(b)
        new Statistics(b.build(), scope)
    }

    def "records successes, failures, durations and the retry histogram"() {
        given:
        Statistics s = stats()

        when:
        s.recordRequestStart("1"); Thread.sleep(5); s.recordRequestSuccess("1", 0)
        s.recordRequestStart("2"); s.recordRequestFailure("2", 2)
        s.recordRequestStart("3"); s.discardRequestRecord("3")
        s.recordRequestSuccess("unknown", 0)

        then:
        s.state().requestsSucceeded == 1
        s.state().requestsFailed == 1
        s.state().requestMinDurationMillis >= 5
        s.state().requestMaxDurationMillis >= 5
        s.requestRetryHistogram() == [1, 0, 1]
        s.state().requestsRetries == 2
        s.calculate().requestsTotal() == 2
        s.calculate().requestAvgSucceededDurationMillis().get() >= 5
    }

    def "averages are empty until something settled; status codes are counted"() {
        given:
        Statistics s = stats()

        expect:
        s.calculate().requestAvgFailedDurationMillis().isEmpty()
        s.calculate().requestAvgSucceededDurationMillis().isEmpty()

        when:
        s.registerStatusCode(404); s.registerStatusCode(404); s.registerStatusCode(500)

        then:
        s.state().requestsWithStatusCode == ["404": 2L, "500": 1L]
    }

    def "registerRetry tracks retries in real time and ignores negatives"() {
        given:
        Statistics s = stats()

        when:
        s.registerRetry(1)
        s.registerRetry(2)
        s.registerRetry(-1)

        then:
        s.state().requestsRetries == 1
        s.requestRetryHistogram() == [0, 0, 1]   // the retry at 1 moved to 2
    }

    def "startCapturing twice throws; reset restores pristine values"() {
        given:
        Statistics s = stats()
        s.startCapturing()

        when:
        s.startCapturing()

        then:
        thrown(IllegalStateException)

        when:
        s.recordRequestStart("1"); s.recordRequestSuccess("1", 0)
        s.reset()

        then:
        s.state().requestsSucceeded == 0
        s.requestRetryHistogram().isEmpty()

        cleanup:
        s.stopCapturing()
    }

    def "persists a record in Crawlee's shape and restores it, rebasing the runtime"() {
        given:
        Statistics s = stats { it.id("spec") }
        s.startCapturing()
        s.recordRequestStart("1"); s.recordRequestSuccess("1", 0)
        s.recordRequestStart("2"); s.recordRequestFailure("2", 1)

        when:
        scope.eventManager().emit(EventType.PERSIST_STATE, new PersistStateEvent(false))
        scope.eventManager().waitForAllListenersToComplete()
        Map record = (Map) KeyValueStore.open(scope, StorageIdentifier.defaultStorage()).getValue("CRAWLEE_CRAWLER_STATISTICS_spec").get()

        then:
        record.keySet().toList().take(6) == ["requestsSucceeded", "requestsFailed", "requestsRetries", "requestsFailedPerMinute", "requestsSucceededPerMinute", "requestMinDurationMillis"]
        record.statsId == "spec"
        record.requestsSucceeded == 1
        record.requestsFailed == 1
        record.requestRetryHistogram == [1, 1]
        record.crawlerStartedAt ==~ /\d{4}-.*Z/
        record.crawlerFinishedAt == null
        record.requestAvgFailedDurationMillis != null
        record.errors instanceof Map

        when:
        s.stopCapturing()
        Statistics restored = stats { it.id("spec") }
        restored.startCapturing()

        then:
        restored.state().requestsSucceeded == 1
        restored.state().requestsFailed == 1
        restored.requestRetryHistogram() == [1, 1]
        restored.state().crawlerStartedAt().isPresent()
        restored.calculate().crawlerRuntimeMillis() >= 0

        cleanup:
        restored.stopCapturing()
    }

    def "an Infinity minimum written as null is restored, and a corrupt record starts from scratch"() {
        given:
        KeyValueStore kvs = KeyValueStore.open(scope, StorageIdentifier.defaultStorage())
        Statistics writer = stats { it.id("inf") }
        writer.startCapturing()
        writer.persistState()
        Map record = (Map) kvs.getValue("CRAWLEE_CRAWLER_STATISTICS_inf").get()
        writer.stopCapturing()

        expect:
        record.requestMinDurationMillis == null
        record.requestAvgSucceededDurationMillis == null

        when:
        Statistics reader = stats { it.id("inf") }
        reader.startCapturing()

        then:
        reader.state().requestMinDurationMillis == StatisticState.NO_DURATION

        when:
        reader.stopCapturing()
        kvs.setValue("CRAWLEE_CRAWLER_STATISTICS_corrupt", [requestsSucceeded: "many"])
        Statistics fresh = stats { it.id("corrupt") }
        fresh.startCapturing()

        then:
        fresh.state().requestsSucceeded == 0

        cleanup:
        fresh.stopCapturing()
    }

    def "custom state extension fields are exposed, persisted and restored; collisions are rejected"() {
        given:
        Statistics s = stats { it.id("ext").stateExtension({ -> [productsFound: 0] as Map<String, Object> }) }
        s.startCapturing()

        when:
        s.state().extension.productsFound = 5
        s.persistState()
        Map record = (Map) KeyValueStore.open(scope, StorageIdentifier.defaultStorage()).getValue("CRAWLEE_CRAWLER_STATISTICS_ext").get()
        s.stopCapturing()
        Statistics restored = stats { it.id("ext").stateExtension({ -> [productsFound: 0, newField: "x"] as Map<String, Object> }) }
        restored.startCapturing()

        then:
        record.productsFound == 5
        restored.state().extension == [productsFound: 5, newField: "x"]

        when:
        stats { it.stateExtension({ -> [requestsFailed: 1] as Map<String, Object> }) }

        then:
        thrown(IllegalArgumentException)

        cleanup:
        restored.stopCapturing()
    }

    def "error snapshotter file names are stable and safe"() {
        given:
        Exception e = new IllegalStateException("Something failed: <bad> chars!")
        e.setStackTrace([new StackTraceElement("a.B", "c", "B.java", 1)] as StackTraceElement[])

        when:
        String name = ErrorSnapshotter.generateFilename(e)

        then:
        name.startsWith("ERROR_SNAPSHOT_")
        name ==~ /[A-Za-z0-9_-]+/
        name.length() <= 250
        name == ErrorSnapshotter.generateFilename(e)
        name.contains("Something-failed")
    }
}
