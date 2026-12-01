package net.taptech.jcrawler.core

import net.taptech.jcrawler.errors.CancelledException
import spock.lang.Specification

class CancellationTokenSpec extends Specification {

    def "checkpoint passes until cancelled, then throws with the reason"() {
        given:
        CancellationToken t = CancellationToken.create()

        when:
        t.checkpoint()

        then:
        noExceptionThrown()

        when:
        t.cancel("timed out")
        t.checkpoint()

        then:
        CancelledException e = thrown()
        e.message == "timed out"
        t.cancelled
        t.reason().get() == "timed out"
    }

    def "listeners run once on cancel, immediately when already cancelled, and failures are swallowed"() {
        given:
        CancellationToken t = CancellationToken.create()
        int calls = 0
        t.onCancel { calls++ }
        t.onCancel { throw new IllegalStateException("boom") }

        when:
        t.cancel("a")
        t.cancel("b")

        then:
        calls == 1
        t.reason().get() == "a"

        when:
        t.onCancel { calls++ }

        then:
        calls == 2
    }

    def "the none token is inert"() {
        given:
        CancellationToken t = CancellationToken.none()

        when:
        t.cancel("x")
        t.checkpoint()

        then:
        !t.cancelled
        noExceptionThrown()
    }
}
