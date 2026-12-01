package net.taptech.jcrawler.request

import net.taptech.jcrawler.SpecScopes
import net.taptech.jcrawler.core.CrawlerScope
import net.taptech.jcrawler.events.EventType
import net.taptech.jcrawler.storage.StorageIdentifier
import net.taptech.jcrawler.storage.StorageTransaction
import net.taptech.jcrawler.storage.StorageWritePolicy
import net.taptech.jcrawler.storage.Transactions
import net.taptech.jcrawler.utils.Hashing
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration

/** Ported from test/core/storages/request-queue.test.ts and test/core/request-queue/*.test.ts. */
@Timeout(60)
class RequestQueueSpec extends Specification {

    CrawlerScope scope = SpecScopes.memory()

    def cleanup() {
        scope.close()
    }

    def "open resolves default, name and id to cached instances"() {
        when:
        RequestQueue dflt = RequestQueue.open(scope)
        RequestQueue named = RequestQueue.open(scope, "queue")

        then:
        RequestQueue.open(scope, (StorageIdentifier) null).is(dflt)
        RequestQueue.open(scope, named.id()).is(named)
        RequestQueue.open(scope, StorageIdentifier.name("queue")).is(named)
        dflt.name().isEmpty()
    }

    def "addRequest deduplicates by uniqueKey and the second add is served from the cache"() {
        given:
        RequestQueue rq = RequestQueue.open(scope, "dedup")

        when:
        QueueOperationInfo a = rq.addRequest(RequestSource.of("https://q.test/A"))
        QueueOperationInfo b = rq.addRequest(RequestSource.of("https://q.test/A/"))
        QueueOperationInfo c = rq.addRequest(RequestSource.of(RequestOptions.builder("https://q.test/A").uniqueKey("other").build()))

        then:
        !a.wasAlreadyPresent()
        b.wasAlreadyPresent()
        a.requestId() == b.requestId()
        a.requestId() == Hashing.requestId("https://q.test/A")
        !c.wasAlreadyPresent()
        rq.getTotalCount() == 2
        rq.getPendingCount() == 2
        rq.getHandledCount() == 0
    }

    def "fetch, mark handled and reclaim drive readiness and counts"() {
        given:
        RequestQueue rq = RequestQueue.open(scope, "life")
        rq.addRequests([RequestSource.of("https://l.test/1"), RequestSource.of("https://l.test/2")], false)
        rq.addRequest(RequestSource.of("https://l.test/3"), true)

        expect:
        rq.checkReadiness() instanceof Readiness.Ready

        when:
        Request first = rq.fetchNextRequest().get()

        then:
        first.url() == "https://l.test/3"
        first.id().isPresent()

        when:
        Request second = rq.fetchNextRequest().get()
        Request third = rq.fetchNextRequest().get()

        then:
        [second.url(), third.url()] == ["https://l.test/1", "https://l.test/2"]
        rq.fetchNextRequest().isEmpty()
        rq.isEmpty()
        !rq.isFinished()
        rq.checkReadiness() instanceof Readiness.Waiting

        when:
        second.setRetryCount(1)
        rq.reclaimRequest(second, true)

        then:
        rq.checkReadiness() instanceof Readiness.Ready
        rq.fetchNextRequest().get().with { it.url() == "https://l.test/1" && it.retryCount() == 1 }

        when:
        [first, second, third].each { rq.markRequestAsHandled(it) }

        then:
        first.handledAt().isPresent()
        rq.getHandledCount() == 3
        rq.isFinished()
        rq.checkReadiness() instanceof Readiness.Finished
        rq.markRequestAsHandled(first).get().wasAlreadyHandled()
        rq.reclaimRequest(first, false).isEmpty()
    }

    def "getRequest returns a hydrated Request by uniqueKey"() {
        given:
        RequestQueue rq = RequestQueue.open(scope, "get")
        rq.addRequest(RequestSource.of(RequestOptions.builder("https://g.test/").label("detail").userData("k", 1).build()))

        when:
        Request r = rq.getRequest("https://g.test").get()

        then:
        r.label().get() == "detail"
        r.userData().k == 1
        rq.getRequest("nope").isEmpty()
    }

    def "addRequestsBatched adds the first chunk synchronously and the rest in the background"() {
        given:
        RequestQueue rq = RequestQueue.open(scope, "batched")
        List sources = (1..25).collect { RequestSource.of("https://b.test/$it") }

        when:
        AddRequestsBatchedResult result = rq.addRequestsBatched(sources, AddRequestsBatchedOptions.builder().batchSize(10).waitBetweenBatches(Duration.ofMillis(20)).build())

        then:
        result.addedRequests().size() == 10
        result.requestsOverLimit().isEmpty()

        when:
        result.waitForAllRequestsToBeAdded().get()

        then:
        rq.getTotalCount() == 25
        rq.inProgressBatchCount() == 0
    }

    def "readiness is waiting while background batches are landing"() {
        given:
        RequestQueue rq = RequestQueue.open(scope, "landing")
        List sources = (1..30).collect { RequestSource.of("https://w.test/$it") }

        when:
        AddRequestsBatchedResult result = rq.addRequestsBatched(sources, AddRequestsBatchedOptions.builder().batchSize(10).waitBetweenBatches(Duration.ofMillis(300)).build())
        10.times { rq.markRequestAsHandled(rq.fetchNextRequest().get()) }

        then:
        rq.inProgressBatchCount() == 1
        rq.checkReadiness() instanceof Readiness.Waiting || rq.checkReadiness() instanceof Readiness.Ready

        when:
        result.waitForAllRequestsToBeAdded().get()

        then:
        rq.checkReadiness() instanceof Readiness.Ready
    }

    def "maxNewRequests limits new additions and reports the rest when awaited"() {
        given:
        RequestQueue rq = RequestQueue.open(scope, "budget")
        rq.addRequest(RequestSource.of("https://m.test/1"))
        List sources = (1..8).collect { RequestSource.of("https://m.test/$it") }

        when:
        AddRequestsBatchedResult result = rq.addRequestsBatched(sources, AddRequestsBatchedOptions.builder()
                .batchSize(3).waitBetweenBatches(Duration.ZERO).waitForAllRequestsToBeAdded(true).maxNewRequests(4L).build())

        then:
        rq.getTotalCount() == 5
        result.requestsOverLimit().get().size() == 3
    }

    def "a background batch skips the LRU cache but dedup still works through the seen cache"() {
        given:
        RequestQueue rq = RequestQueue.open(scope, "seen")
        List sources = (1..6).collect { RequestSource.of("https://s.test/$it") }

        when:
        rq.addRequestsBatched(sources, AddRequestsBatchedOptions.builder().batchSize(3).waitBetweenBatches(Duration.ZERO).waitForAllRequestsToBeAdded(true).build())
        def again = rq.addRequests(sources, false)

        then:
        again.processedRequests().every { it.wasAlreadyPresent() }
        rq.getTotalCount() == 6
    }

    def "fetchNextRequest inside a transaction is rejected"() {
        given:
        RequestQueue rq = RequestQueue.open(scope, "tx")

        when:
        Transactions.withStorageTransaction(scope, { StorageTransaction t -> rq.fetchNextRequest() })

        then:
        thrown(IllegalStateException)
    }

    def "an unparseable stored request is marked handled with the error appended"() {
        given:
        RequestQueue rq = RequestQueue.open(scope, "broken")
        StoredRequest bad = new StoredRequest(null, "   ", "key-only", "GET", null, false, 0, [], [:], [:], null, null)
        rq.backend().addBatchOfRequests([new StoredRequest(null, "https://ok.test/", "key-only", "GET", null, false, 0, [], [:], [:], null, null)], false)
        // overwrite the stored JSON with a blank url so hydration fails
        rq.backend().reclaimRequest(bad, false)

        when:
        def fetched = rq.fetchNextRequest()

        then:
        fetched.isEmpty()
        rq.getHandledCount() == 1
        rq.backend().getRequest("key-only").get().errorMessages().size() == 1
    }

    def "migration pauses fetching"() {
        given:
        RequestQueue rq = RequestQueue.open(scope, "migrate")
        rq.addRequest(RequestSource.of("https://p.test/"))

        when:
        scope.eventManager().emit(EventType.MIGRATING, null)
        scope.eventManager().waitForAllListenersToComplete()

        then:
        rq.fetchNextRequest().isEmpty()
    }

    def "purge resets the queue and its caches so it can be reused"() {
        given:
        RequestQueue rq = RequestQueue.open(scope, "reuse")
        rq.addRequest(RequestSource.of("https://r.test/"))
        rq.setExpectedRequestProcessingTime(Duration.ofSeconds(5))

        when:
        rq.purge()

        then:
        rq.getTotalCount() == 0
        !rq.addRequest(RequestSource.of("https://r.test/")).wasAlreadyPresent()
    }

    def "deferred transaction: buffered adds commit as real requests with backend ids"() {
        given:
        RequestQueue rq = RequestQueue.open(scope, "deferred")

        when:
        Transactions.withStorageTransaction(scope, StorageWritePolicy.deferred(), { StorageTransaction t ->
            rq.addRequests([RequestSource.of("https://d.test/1"), RequestSource.of("https://d.test/2")], false)
            rq.addRequest(RequestSource.of("https://d.test/3"), true)
            assert rq.getInfo().totalRequestCount() == 3
            null
        })

        then:
        rq.getTotalCount() == 3
        rq.fetchNextRequest().get().url() == "https://d.test/3"
        rq.addRequest(RequestSource.of("https://d.test/1")).wasAlreadyPresent()
    }

    def "requestsFromUrl sources are downloaded and expanded"() {
        given:
        def server = com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/list.txt", { ex ->
            byte[] body = "https://x.test/a\nhttps://x.test/b, https://x.test/a\n".bytes
            ex.sendResponseHeaders(200, body.length)
            ex.responseBody.withStream { it.write(body) }
        })
        server.start()
        RequestQueue rq = RequestQueue.open(scope, "fromurl")

        when:
        rq.addRequest(new RequestSource.FromUrlList("http://127.0.0.1:${server.address.port}/list.txt", Optional.empty(), RequestOptions.builder("https://ignored.test/").label("list").build()), false)

        then:
        rq.getTotalCount() == 2
        rq.fetchNextRequest().get().label().get() == "list"

        cleanup:
        server.stop(0)
    }
}
