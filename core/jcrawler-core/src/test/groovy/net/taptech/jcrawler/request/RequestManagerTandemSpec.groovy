package net.taptech.jcrawler.request

import net.taptech.jcrawler.SpecScopes
import net.taptech.jcrawler.core.CrawlerScope
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration

/** Ported from test/core/request-manager-tandem.test.ts. */
@Timeout(30)
class RequestManagerTandemSpec extends Specification {

    CrawlerScope scope = SpecScopes.memory()

    def cleanup() {
        scope.close()
    }

    def "drains the loader into the manager at the forefront and counts both"() {
        given:
        RequestList list = RequestList.open(scope, null, ["https://t.test/a", "https://t.test/b"].collect { RequestSource.of(it) })
        RequestQueue queue = RequestQueue.open(scope, "tq")
        queue.addRequest(RequestSource.of("https://t.test/queued"))
        RequestManagerTandem tandem = new RequestManagerTandem(list, queue)

        expect:
        tandem.getTotalCount() == 3
        tandem.getPendingCount() == 3
        tandem.checkReadiness() instanceof Readiness.Ready

        when:
        Request first = tandem.fetchNextRequest().get()

        then:
        first.url() == "https://t.test/a"
        list.getHandledCount() == 1

        when:
        tandem.markRequestAsHandled(first)
        Request second = tandem.fetchNextRequest().get()
        tandem.markRequestAsHandled(second)
        Request third = tandem.fetchNextRequest().get()
        tandem.markRequestAsHandled(third)

        then:
        [second.url(), third.url()] == ["https://t.test/b", "https://t.test/queued"]
        tandem.fetchNextRequest().isEmpty()
        tandem.checkReadiness() instanceof Readiness.Finished
        tandem.getHandledCount() == 3
    }

    def "a failed transfer drops the request and returns nothing for that round"() {
        given:
        RequestList list = RequestList.open(scope, null, [RequestSource.of("https://f.test/a")])
        RequestManager failing = Stub(RequestManager) {
            addRequest(_, _) >> { throw new IllegalStateException("backend down") }
            fetchNextRequest() >> Optional.empty()
            checkReadiness() >> Readiness.FINISHED
        }
        RequestManagerTandem tandem = new RequestManagerTandem(list, failing)

        when:
        def result = tandem.fetchNextRequest()

        then:
        result.isEmpty()
        list.checkReadiness() instanceof Readiness.Finished
    }

    def "a lazily opened manager receives the processing-time hint and pacing signals once resolved"() {
        given:
        RequestList list = RequestList.open(scope, null, [RequestSource.of("https://l.test/a")])
        RequestQueue queue = RequestQueue.open(scope, "lazy")
        int opened = 0
        RequestManagerTandem tandem = new RequestManagerTandem(list, { -> opened++; queue } as java.util.function.Supplier)

        when:
        tandem.setExpectedRequestProcessingTime(Duration.ofSeconds(9))

        then:
        !tandem.recordPacingSignal(new PacingSignal.MinIntervalEverywhere(Duration.ofSeconds(1), PacingScope.HOSTNAME))
        opened == 0

        when:
        tandem.addRequest(RequestSource.of("https://l.test/b"))

        then:
        opened == 1
        tandem.getTotalCount() == 2
    }
}
