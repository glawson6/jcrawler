package net.taptech.jcrawler.request

import net.taptech.jcrawler.SpecScopes
import net.taptech.jcrawler.core.CrawlerScope
import org.slf4j.LoggerFactory
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicInteger

/** Ported from test/core/storages/batched-adds.test.ts. */
@Timeout(30)
class BatchedAddsSpec extends Specification {

    CrawlerScope scope = SpecScopes.memory()

    def cleanup() {
        scope.close()
    }

    static List<RequestSource> urls(int n) {
        (1..n).collect { RequestSource.of("https://b.test/$it") }
    }

    static List<ProcessedRequest> accept(List<RequestSource> chunk) {
        chunk.collect { new ProcessedRequest(((RequestSource.Url) it).url(), "id", false, false) }
    }

    def "first chunk is processed synchronously, the rest in the background with pacing"() {
        given:
        List<List<Integer>> chunks = Collections.synchronizedList([])
        List<Boolean> initialFlags = Collections.synchronizedList([])
        AtomicInteger tracked = new AtomicInteger()

        when:
        AddRequestsBatchedResult result = BatchedAdds.drain(scope, urls(7).iterator(),
                AddRequestsBatchedOptions.builder().batchSize(3).waitBetweenBatches(Duration.ofMillis(10)).build(),
                { chunk, isInitial -> chunks << chunk.size(); initialFlags << isInitial; accept(chunk) },
                { CompletableFuture f -> tracked.incrementAndGet() }, LoggerFactory.getLogger("spec"))

        then:
        result.addedRequests().size() == 3
        initialFlags[0] == true
        tracked.get() == 1

        when:
        List rest = result.waitForAllRequestsToBeAdded().get()

        then:
        rest.size() == 4
        chunks == [3, 3, 1]
        initialFlags == [true, false, false]
    }

    def "waitForAllRequestsToBeAdded processes everything inline"() {
        when:
        AddRequestsBatchedResult result = BatchedAdds.drain(scope, urls(5).iterator(),
                AddRequestsBatchedOptions.builder().batchSize(2).waitBetweenBatches(Duration.ZERO).waitForAllRequestsToBeAdded(true).build(),
                { chunk, isInitial -> accept(chunk) }, null, LoggerFactory.getLogger("spec"))

        then:
        result.addedRequests().size() == 5
        result.waitForAllRequestsToBeAdded().isDone()
        result.requestsOverLimit().isEmpty()
    }

    def "maxNewRequests shrinks chunks, stops consuming, and reports leftovers only when awaited"() {
        given:
        List<Integer> sizes = Collections.synchronizedList([])

        when:
        AddRequestsBatchedResult awaited = BatchedAdds.drain(scope, urls(10).iterator(),
                AddRequestsBatchedOptions.builder().batchSize(4).waitBetweenBatches(Duration.ZERO).waitForAllRequestsToBeAdded(true).maxNewRequests(6L).build(),
                { chunk, isInitial -> sizes << chunk.size(); accept(chunk) }, null, LoggerFactory.getLogger("spec"))

        then:
        sizes == [4, 2]
        awaited.addedRequests().size() == 6
        awaited.requestsOverLimit().get().size() == 4

        when:
        AddRequestsBatchedResult notAwaited = BatchedAdds.drain(scope, urls(10).iterator(),
                AddRequestsBatchedOptions.builder().batchSize(4).waitBetweenBatches(Duration.ZERO).maxNewRequests(6L).build(),
                { chunk, isInitial -> accept(chunk) }, null, LoggerFactory.getLogger("spec"))
        notAwaited.waitForAllRequestsToBeAdded().get()

        then:
        notAwaited.requestsOverLimit().isEmpty()
    }

    def "duplicates do not consume the budget"() {
        when:
        AddRequestsBatchedResult result = BatchedAdds.drain(scope, urls(6).iterator(),
                AddRequestsBatchedOptions.builder().batchSize(2).waitBetweenBatches(Duration.ZERO).waitForAllRequestsToBeAdded(true).maxNewRequests(2L).build(),
                { chunk, isInitial -> chunk.collect { new ProcessedRequest(((RequestSource.Url) it).url(), "id", true, false) } }, null, LoggerFactory.getLogger("spec"))

        then:
        result.addedRequests().size() == 6
        result.requestsOverLimit().get().isEmpty()
    }

    def "an empty input yields an empty result"() {
        when:
        AddRequestsBatchedResult result = BatchedAdds.drain(scope, [].iterator(), AddRequestsBatchedOptions.defaults(),
                { chunk, isInitial -> accept(chunk) }, null, LoggerFactory.getLogger("spec"))

        then:
        result.addedRequests().isEmpty()
        result.waitForAllRequestsToBeAdded().get().isEmpty()
    }

    def "a failing background chunk is logged and surfaces only through the future"() {
        when:
        AddRequestsBatchedResult result = BatchedAdds.drain(scope, urls(4).iterator(),
                AddRequestsBatchedOptions.builder().batchSize(2).waitBetweenBatches(Duration.ZERO).build(),
                { chunk, isInitial -> if (!isInitial) throw new IllegalStateException("bg"); accept(chunk) }, null, LoggerFactory.getLogger("spec"))
        result.waitForAllRequestsToBeAdded().get()

        then:
        def e = thrown(java.util.concurrent.ExecutionException)
        e.cause.message == "bg"
        result.addedRequests().size() == 2
    }
}
