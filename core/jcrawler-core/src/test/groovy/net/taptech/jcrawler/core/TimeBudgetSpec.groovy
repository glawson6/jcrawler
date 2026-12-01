package net.taptech.jcrawler.core

import spock.lang.Specification

import java.time.Duration
import java.util.function.LongSupplier

class TimeBudgetSpec extends Specification {

    long now = 0
    LongSupplier clock = { -> now } as LongSupplier

    def "remaining shrinks with the clock and hits zero at the deadline"() {
        given:
        TimeBudget b = TimeBudget.of(Duration.ofMillis(100), clock)

        expect:
        b.remaining() == Duration.ofMillis(100)
        !b.expired()

        when:
        now = 60_000_000L

        then:
        b.remaining() == Duration.ofMillis(40)

        when:
        now = 100_000_000L

        then:
        b.expired()
        b.remaining() == Duration.ZERO
    }

    def "extend pushes the deadline out"() {
        given:
        TimeBudget b = TimeBudget.of(Duration.ofMillis(10), clock)
        now = 10_000_000L

        expect:
        b.expired()

        when:
        b.extend(Duration.ofMillis(50))

        then:
        !b.expired()
        b.remaining() == Duration.ofMillis(50)
    }

    def "unbounded budgets never expire and ignore extend"() {
        given:
        TimeBudget b = TimeBudget.unbounded()

        when:
        b.extend(Duration.ofSeconds(1))

        then:
        !b.expired()
        b.isUnbounded()
        b.remainingOr(Duration.ofSeconds(3)) == Duration.ofSeconds(3)
    }

    def "min picks the earlier deadline"() {
        given:
        TimeBudget a = TimeBudget.of(Duration.ofMillis(100), clock)
        TimeBudget b = TimeBudget.of(Duration.ofMillis(30), clock)

        expect:
        a.min(b).remaining() == Duration.ofMillis(30)
        TimeBudget.unbounded().min(b).remaining() <= Duration.ofMillis(30)
    }

    def "negative durations are rejected"() {
        when:
        TimeBudget.of(Duration.ofMillis(-1))

        then:
        thrown(IllegalArgumentException)
    }
}
