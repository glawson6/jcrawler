package net.taptech.jcrawler.http.client

import spock.lang.Specification

import java.time.Duration
import java.time.Instant

class RetryAfterSpec extends Specification {

    def "parses seconds, http dates, and rejects garbage"() {
        given:
        Instant now = Instant.parse("2026-01-01T00:00:00Z")

        expect:
        RetryAfter.parse("120", now).get() == Duration.ofSeconds(120)
        RetryAfter.parse(" 5 ", now).get() == Duration.ofSeconds(5)
        RetryAfter.parse("Thu, 01 Jan 2026 00:01:30 GMT", now).get() == Duration.ofSeconds(90)
        RetryAfter.parse("Wed, 31 Dec 2025 00:00:00 GMT", now).get() == Duration.ZERO
        RetryAfter.parse("soon", now).empty
        RetryAfter.parse(null, now).empty
        RetryAfter.parse("", now).empty
    }
}
