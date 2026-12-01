package net.taptech.jcrawler.request

import net.taptech.jcrawler.SpecScopes
import net.taptech.jcrawler.core.CrawlerScope
import net.taptech.jcrawler.storage.fs.FileSystemStorageBackend
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 100 virtual threads hammering one queue: counts stay consistent and no request is handed out twice. */
@Timeout(120)
class RequestQueueConcurrencySpec extends Specification {

    @TempDir
    Path tmp

    def "memory queue stays consistent under concurrent add, fetch, reclaim and handle"() {
        given:
        CrawlerScope scope = SpecScopes.memory()

        expect:
        hammer(RequestQueue.open(scope, "hammer"))

        cleanup:
        scope.close()
    }

    def "file-system queue stays consistent under concurrent use and flushes everything on teardown"() {
        given:
        CrawlerScope scope = SpecScopes.fs(tmp.resolve("storage"))
        RequestQueue rq = RequestQueue.open(scope, "hammer-fs")

        expect:
        hammer(rq)

        when:
        scope.storageBackend().teardown()
        RequestQueue reopened = RequestQueue.open(SpecScopes.fs(tmp.resolve("storage"), false), "hammer-fs")

        then:
        reopened.getHandledCount() == 1000
        reopened.isFinished()

        cleanup:
        scope.close()
    }

    private static boolean hammer(RequestQueue rq) {
        int workers = 100
        int perWorker = 10
        ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()
        CountDownLatch start = new CountDownLatch(1)
        Set<String> handedOut = ConcurrentHashMap.newKeySet()
        List<Throwable> errors = Collections.synchronizedList([])
        (0..<workers).each { w ->
            pool.submit {
                try {
                    start.await()
                    (0..<perWorker).each { i -> rq.addRequest(RequestSource.of("https://h.test/${w}/${i}")) }
                    // some duplicates from a neighbour
                    rq.addRequest(RequestSource.of("https://h.test/${(w + 1) % workers}/0"))
                } catch (Throwable t) {
                    errors << t
                }
            }
        }
        start.countDown()
        pool.shutdown()
        assert pool.awaitTermination(60, TimeUnit.SECONDS)
        assert errors.isEmpty()
        assert rq.getTotalCount() == workers * perWorker

        ExecutorService consumers = Executors.newVirtualThreadPerTaskExecutor()
        (0..<workers).each {
            consumers.submit {
                try {
                    while (true) {
                        Optional<Request> next = rq.fetchNextRequest()
                        if (next.isEmpty()) {
                            if (rq.isFinished()) break
                            Thread.sleep(2)
                            continue
                        }
                        Request r = next.get()
                        assert handedOut.add(r.uniqueKey() + "#" + r.retryCount()) : "handed out twice: " + r.uniqueKey()
                        if (r.retryCount() == 0 && r.url().endsWith("/1")) {
                            r.setRetryCount(1)
                            rq.reclaimRequest(r, false)
                        } else {
                            rq.markRequestAsHandled(r)
                        }
                    }
                } catch (Throwable t) {
                    errors << t
                }
            }
        }
        consumers.shutdown()
        assert consumers.awaitTermination(90, TimeUnit.SECONDS)
        assert errors.isEmpty()
        assert rq.getHandledCount() == workers * perWorker
        assert rq.isFinished()
        return true
    }
}
