package net.taptech.jcrawler.request

import spock.lang.Specification

import java.time.Instant

class ReadinessSpec extends Specification {

    def "join: ready > waiting(earliest) > stalled > finished"() {
        given:
        Instant t1 = Instant.parse("2026-01-01T00:00:00Z")
        Instant t2 = Instant.parse("2026-01-01T00:01:00Z")

        expect:
        Readiness.join(Readiness.READY, Readiness.FINISHED) instanceof Readiness.Ready
        Readiness.join(Readiness.stalled("x"), Readiness.READY) instanceof Readiness.Ready
        Readiness.join(Readiness.waiting(t2), Readiness.waiting(t1)) == Readiness.waiting(t1)
        Readiness.join(Readiness.waiting(t2), Readiness.waiting()) == Readiness.waiting()
        Readiness.join(Readiness.waiting(t1), Readiness.stalled("x")) == Readiness.waiting(t1)
        Readiness.join(Readiness.FINISHED, Readiness.stalled("x")) == Readiness.stalled("x")
        Readiness.join(Readiness.FINISHED, Readiness.FINISHED) instanceof Readiness.Finished
    }
}
