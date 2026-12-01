package net.taptech.jcrawler.basic.crawler

import net.taptech.jcrawler.basic.errors.ContextPipelineInterruptedException
import net.taptech.jcrawler.basic.errors.RequestThrottledException
import net.taptech.jcrawler.basic.errors.RetryRequestException
import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions
import net.taptech.jcrawler.basic.statistics.FinalStatistics
import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.core.CrawlerScope
import net.taptech.jcrawler.errors.CriticalException
import net.taptech.jcrawler.errors.NonRetryableException
import net.taptech.jcrawler.errors.RequestTimeoutException
import net.taptech.jcrawler.errors.SessionException
import net.taptech.jcrawler.request.Request
import net.taptech.jcrawler.request.RequestOptions
import net.taptech.jcrawler.request.RequestQueue
import net.taptech.jcrawler.request.RequestSource
import net.taptech.jcrawler.storage.Dataset
import net.taptech.jcrawler.storage.KeyValueStore
import net.taptech.jcrawler.storage.StorageIdentifier
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** Ported from test/core/crawlers/basic-crawler.test.ts (core lifecycle and retry semantics). */
@Timeout(120)
class BasicCrawlerSpec extends Specification {

    CrawlerScope scope

    def setup() {
        scope = CrawlerScope.builder().name("crawler-spec")
                .configuration(Configuration.builder().persistStorage(false).persistStateInterval(Duration.ofHours(1)).build()).build()
    }

    def cleanup() {
        scope.close()
    }

    static List<RequestSource> urls(int n, String prefix = "https://example.com/") {
        (1..n).collect { RequestSource.of("${prefix}${it}".toString()) }
    }

    BasicCrawlerOptions.Builder<CrawlingContext> options() {
        BasicCrawlerOptions.<CrawlingContext> builder().scope(scope).statusMessageLoggingInterval(Duration.ofHours(1)).maxConcurrency(5)
    }

    def "processes all requests, marks them handled, and reports final statistics"() {
        given:
        ConcurrentLinkedQueue<String> seen = new ConcurrentLinkedQueue<>()
        BasicCrawler<CrawlingContext> crawler = BasicCrawler.create(options()
                .requestHandler({ ctx -> seen << ctx.request().url(); ctx.pushData([url: ctx.request().url()]) }).build())

        when:
        FinalStatistics stats = crawler.run(urls(7), EnqueueUrlsOptions.defaults())

        then:
        seen.toSet() == urls(7).collect { it.url() }.toSet()
        stats.requestsSucceeded() == 7
        stats.requestsFailed() == 0
        stats.retryHistogram() == [7]
        Dataset.open(scope, StorageIdentifier.defaultStorage()).getData().items().size() == 7
        crawler.getRequestManager().getHandledCount() == 7
        crawler.getRequestManager().getPendingCount() == 0
        !crawler.running
        crawler.hasFinishedBefore()
    }

    def "retries a failing request maxRequestRetries times, then fails it and calls failedRequestHandler"() {
        given:
        AtomicInteger attempts = new AtomicInteger()
        List<String> errorHandlerCalls = new CopyOnWriteArrayList<>()
        List<Throwable> failed = new CopyOnWriteArrayList<>()
        BasicCrawler<CrawlingContext> crawler = BasicCrawler.create(options().maxRequestRetries(2)
                .requestHandler({ ctx -> attempts.incrementAndGet(); throw new IllegalStateException("boom " + ctx.request().retryCount()) })
                .errorHandler({ ctx, e -> errorHandlerCalls << e.message })
                .failedRequestHandler({ ctx, e -> failed << e })
                .build())

        when:
        FinalStatistics stats = crawler.run(urls(1), EnqueueUrlsOptions.defaults())

        then:
        attempts.get() == 3
        errorHandlerCalls == ["boom 0", "boom 1"]
        failed.size() == 1
        failed[0].message == "boom 2"
        stats.requestsFailed() == 1
        stats.requestsSucceeded() == 0
        stats.retryHistogram() == [0, 0, 1]
        crawler.statistics().errorTracker().total() == 1
        crawler.statistics().errorTrackerRetry().total() == 2
    }

    def "noRetry and NonRetryableException fail immediately; RetryRequestException retries beyond maxRetries; per-request maxRetries wins"() {
        given:
        Map<String, Integer> attempts = new java.util.concurrent.ConcurrentHashMap<>()
        BasicCrawler<CrawlingContext> crawler = BasicCrawler.create(options().maxRequestRetries(1)
                .requestHandler({ ctx ->
                    String path = URI.create(ctx.request().url()).path
                    int n = attempts.merge(path, 1, Integer::sum)
                    switch (path) {
                        case "/noretry": throw new IllegalStateException("x")
                        case "/nonretryable": throw new NonRetryableException("fatal")
                        case "/retryme": if (n < 4) throw new RetryRequestException("again"); break
                        case "/max3": throw new IllegalStateException("y")
                    }
                }).build())
        List<RequestSource> sources = [
                RequestSource.of(RequestOptions.builder("https://example.com/noretry").noRetry(true).build()),
                RequestSource.of("https://example.com/nonretryable"),
                RequestSource.of("https://example.com/retryme"),
                RequestSource.of(RequestOptions.builder("https://example.com/max3").maxRetries(3).build()),
        ]

        when:
        FinalStatistics stats = crawler.run(sources, EnqueueUrlsOptions.defaults())

        then:
        attempts["/noretry"] == 1
        attempts["/nonretryable"] == 1
        attempts["/retryme"] == 4
        attempts["/max3"] == 4
        stats.requestsSucceeded() == 1
        stats.requestsFailed() == 3
    }

    def "a CriticalException aborts the whole run"() {
        given:
        BasicCrawler<CrawlingContext> crawler = BasicCrawler.create(options()
                .requestHandler({ ctx -> throw new CriticalException("stop everything") }).build())

        when:
        crawler.run(urls(3), EnqueueUrlsOptions.defaults())

        then:
        CriticalException e = thrown()
        e.message == "stop everything"
        !crawler.running
    }

    def "SessionException retires the session and retries without marking the session bad"() {
        given:
        AtomicInteger attempts = new AtomicInteger()
        List<String> sessions = new CopyOnWriteArrayList<>()
        BasicCrawler<CrawlingContext> crawler = BasicCrawler.create(options().maxRequestRetries(2)
                .requestHandler({ ctx ->
                    sessions << ctx.session().id()
                    if (attempts.incrementAndGet() == 1) throw new SessionException("blocked")
                }).build())

        when:
        FinalStatistics stats = crawler.run(urls(1), EnqueueUrlsOptions.defaults())

        then:
        stats.requestsSucceeded() == 1
        attempts.get() == 2
        sessions.size() == 2
        crawler.sessionPool().getSession(sessions[0]).isEmpty()   // retired
    }

    def "skipRequest settles the request without failure and reports it; storage writes are rolled back"() {
        given:
        List<SkippedRequestCallback.SkippedRequest> skipped = new CopyOnWriteArrayList<>()
        BasicCrawler<CrawlingContext> crawler = BasicCrawler.create(options()
                .onSkippedRequest({ s -> skipped << s })
                .requestHandler({ ctx ->
                    ctx.pushData([url: ctx.request().url()])
                    if (ctx.request().url().endsWith("/2")) ctx.skipRequest("not interesting")
                }).build())

        when:
        FinalStatistics stats = crawler.run(urls(3), EnqueueUrlsOptions.defaults())

        then:
        stats.requestsSucceeded() == 2
        stats.requestsFailed() == 0
        skipped.size() == 1
        skipped[0].reason() == SkippedRequestReason.MANUAL
        skipped[0].message().get() == "not interesting"
        Dataset.open(scope, StorageIdentifier.defaultStorage()).getData().items()*.url.toSet() == ["https://example.com/1", "https://example.com/3"].toSet()
        crawler.getRequestManager().getHandledCount() == 3
    }

    def "a failing handler rolls back its dataset writes, a succeeding one commits them, afterStorageCommit runs"() {
        given:
        List<String> committed = new CopyOnWriteArrayList<>()
        BasicCrawler<CrawlingContext> crawler = BasicCrawler.create(options().maxRequestRetries(0)
                .requestHandler({ ctx ->
                    ctx.pushData([url: ctx.request().url()])
                    ctx.afterStorageCommit({ err -> committed << ctx.request().url() })
                    if (ctx.request().url().endsWith("/fail")) throw new IllegalStateException("x")
                }).build())

        when:
        crawler.run([RequestSource.of("https://example.com/ok"), RequestSource.of("https://example.com/fail")], EnqueueUrlsOptions.defaults())

        then:
        Dataset.open(scope, StorageIdentifier.defaultStorage()).getData().items()*.url == ["https://example.com/ok"]
        committed == ["https://example.com/ok"]
    }

    def "maxRequestsPerCrawl stops dispatching and budgets enqueued requests"() {
        given:
        AtomicInteger handled = new AtomicInteger()
        BasicCrawler<CrawlingContext> crawler = BasicCrawler.create(options().maxRequestsPerCrawl(3L).maxConcurrency(1)
                .requestHandler({ ctx -> handled.incrementAndGet() }).build())

        when:
        FinalStatistics stats = crawler.run(urls(10), EnqueueUrlsOptions.defaults())

        then:
        stats.requestsSucceeded() == 3
        handled.get() == 3
    }

    def "maxCrawlDepth prevents deeper requests enqueued from handlers"() {
        given:
        List<String> handled = new CopyOnWriteArrayList<>()
        BasicCrawler<CrawlingContext> crawler = BasicCrawler.create(options().maxCrawlDepth(1).maxConcurrency(1)
                .requestHandler({ ctx ->
                    handled << ctx.request().url()
                    ctx.addRequests([RequestSource.of(ctx.request().url() + "/child")])
                }).build())

        when:
        crawler.run([RequestSource.of("https://example.com/root")], EnqueueUrlsOptions.defaults())

        then:
        handled.toSet() == ["https://example.com/root", "https://example.com/root/child"].toSet()
    }

    def "keepAlive keeps the crawler running until stop() is called"() {
        given:
        AtomicInteger handled = new AtomicInteger()
        BasicCrawler<CrawlingContext> crawler = BasicCrawler.create(options().keepAlive(true)
                .requestHandler({ ctx -> handled.incrementAndGet() }).build())
        Thread runner = Thread.startVirtualThread({ crawler.run(urls(2), EnqueueUrlsOptions.defaults()) })

        when:
        waitUntil { handled.get() == 2 }
        Thread.sleep(300)

        then:
        runner.alive
        crawler.running

        when:
        crawler.addRequests([RequestSource.of("https://example.com/late")])
        waitUntil { handled.get() == 3 }
        crawler.stop("done")
        runner.join(10000)

        then:
        !runner.alive
        !crawler.running
    }

    def "useState is persisted per crawler id and restored on the next run"() {
        given:
        BasicCrawler<CrawlingContext> crawler = BasicCrawler.create(options().id("stateful")
                .requestHandler({ ctx ->
                    Map<String, Object> state = ctx.useState({ -> [count: 0] as Map<String, Object> })
                    state.count = ((int) state.count) + 1
                }).build())

        when:
        crawler.run(urls(3), EnqueueUrlsOptions.defaults())

        then:
        KeyValueStore.open(scope, StorageIdentifier.defaultStorage()).getValue("CRAWLEE_STATE_stateful").get().count == 3
    }

    def "a handler that exceeds requestHandlerTimeout is retried as a timeout; extendTimeout keeps a slow handler alive"() {
        given:
        AtomicInteger slowAttempts = new AtomicInteger()
        List<Throwable> failures = new CopyOnWriteArrayList<>()
        BasicCrawler<CrawlingContext> crawler = BasicCrawler.create(options().requestHandlerTimeout(Duration.ofMillis(300)).maxRequestRetries(1)
                .requestHandler({ ctx ->
                    if (ctx.request().url().endsWith("/slow")) {
                        slowAttempts.incrementAndGet()
                        Thread.sleep(700)
                    } else {
                        ctx.extendTimeout(Duration.ofSeconds(5))
                        Thread.sleep(600)
                    }
                })
                .failedRequestHandler({ ctx, e -> failures << e })
                .build())

        when:
        FinalStatistics stats = crawler.run([RequestSource.of("https://example.com/slow"), RequestSource.of("https://example.com/extended")], EnqueueUrlsOptions.defaults())

        then:
        slowAttempts.get() == 2
        failures.size() == 1
        failures[0] instanceof RequestTimeoutException
        stats.requestsSucceeded() == 1
        stats.requestsFailed() == 1
    }

    def "status messages go to the callback when configured"() {
        given:
        List<String> messages = new CopyOnWriteArrayList<>()
        BasicCrawler<CrawlingContext> crawler = BasicCrawler.create(options().statusMessageLoggingInterval(Duration.ofSeconds(1))
                .statusMessageCallback({ u -> messages << u.message() })
                .requestHandler({ ctx -> Thread.sleep(400) }).build())

        when:
        crawler.run(urls(6), EnqueueUrlsOptions.defaults())

        then:
        !messages.isEmpty()
        messages.every { it.startsWith("Crawled ") || it.startsWith("Experiencing problems") }
    }

    def "a throttled request is reclaimed to the front without counting a retry"() {
        given:
        AtomicInteger attempts = new AtomicInteger()
        BasicCrawler<CrawlingContext> crawler = BasicCrawler.create(options().maxRequestRetries(0)
                .requestHandler({ ctx -> if (attempts.incrementAndGet() == 1) throw new RequestThrottledException() }).build())

        when:
        FinalStatistics stats = crawler.run(urls(1), EnqueueUrlsOptions.defaults())

        then:
        attempts.get() == 2
        stats.requestsSucceeded() == 1
        stats.retryHistogram() == [1]
    }

    def "the router is the default handler; routes see their label"() {
        given:
        List<String> calls = new CopyOnWriteArrayList<>()
        BasicCrawler<CrawlingContext> crawler = BasicCrawler.create(options().build())
        crawler.router().addHandler("DETAIL", { ctx -> calls << "detail:" + ctx.request().url() })
        crawler.router().addDefaultHandler({ ctx -> calls << "default:" + ctx.request().url() })

        when:
        crawler.run([RequestSource.of(RequestOptions.builder("https://example.com/d").label("DETAIL").build()), RequestSource.of("https://example.com/x")], EnqueueUrlsOptions.defaults())

        then:
        calls.toSet() == ["detail:https://example.com/d", "default:https://example.com/x"].toSet()
    }

    def "a second run continues the same queue instead of reprocessing handled requests"() {
        given:
        AtomicInteger handled = new AtomicInteger()
        BasicCrawler<CrawlingContext> crawler = BasicCrawler.create(options().requestHandler({ ctx -> handled.incrementAndGet() }).build())

        when:
        crawler.run(urls(2), EnqueueUrlsOptions.defaults())
        crawler.run(urls(3), EnqueueUrlsOptions.defaults())   // 2 already handled, 1 new

        then:
        handled.get() == 3
    }

    def "an injected request manager is used and never purged"() {
        given:
        RequestQueue queue = RequestQueue.open(scope, StorageIdentifier.name("injected"))
        queue.addRequest(RequestSource.of("https://example.com/pre"))
        List<String> seen = new CopyOnWriteArrayList<>()
        BasicCrawler<CrawlingContext> crawler = BasicCrawler.create(options().requestManager(queue)
                .requestHandler({ ctx -> seen << ctx.request().url() }).build())

        when:
        crawler.run()

        then:
        seen == ["https://example.com/pre"]
        crawler.getRequestManager().is(queue)
    }

    def "running twice concurrently is refused"() {
        given:
        BasicCrawler<CrawlingContext> crawler = BasicCrawler.create(options().keepAlive(true).requestHandler({ ctx -> }).build())
        Thread runner = Thread.startVirtualThread({ crawler.run() })
        waitUntil { crawler.running }

        when:
        crawler.run()

        then:
        thrown(IllegalStateException)

        cleanup:
        crawler.stop()
        runner.join(10000)
    }

    private static void waitUntil(Closure<Boolean> condition) {
        long deadline = System.currentTimeMillis() + 20000
        while (!condition.call()) {
            if (System.currentTimeMillis() > deadline) throw new AssertionError("condition not met in time")
            Thread.sleep(20)
        }
    }
}
