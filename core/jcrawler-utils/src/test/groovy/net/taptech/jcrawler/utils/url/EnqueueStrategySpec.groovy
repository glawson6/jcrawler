package net.taptech.jcrawler.utils.url

import spock.lang.Specification

/** Ported from test/utils/url.test.ts. */
class EnqueueStrategySpec extends Specification {

    private static boolean match(EnqueueStrategy strategy, String target, String origin) {
        strategy.matches(URI.create(target), URI.create(origin))
    }

    def "all matches regardless of host, domain, or scheme"() {
        expect:
        match(EnqueueStrategy.ALL, "https://other.test/page", "http://example.com/sitemap.xml")
    }

    def "same-hostname matches only the exact host, regardless of port"() {
        expect:
        match(EnqueueStrategy.SAME_HOSTNAME, "http://example.com/a", "http://example.com/sitemap.xml")
        match(EnqueueStrategy.SAME_HOSTNAME, "http://example.com:8080/a", "http://example.com/sitemap.xml")
        !match(EnqueueStrategy.SAME_HOSTNAME, "http://www.example.com/a", "http://example.com/sitemap.xml")
    }

    def "same-domain matches across subdomains but not across registrable domains"() {
        expect:
        match(EnqueueStrategy.SAME_DOMAIN, "http://www.example.com/a", "http://example.com/sitemap.xml")
        !match(EnqueueStrategy.SAME_DOMAIN, "http://example.org/a", "http://example.com/sitemap.xml")
    }

    def "same-domain on a host without a registrable domain falls back to same-hostname"() {
        expect:
        match(EnqueueStrategy.SAME_DOMAIN, "https://10.0.0.5/a", "http://10.0.0.5/sitemap.xml")
        match(EnqueueStrategy.SAME_DOMAIN, "http://localhost:3001/a", "https://localhost:3000/sitemap.xml")
        !match(EnqueueStrategy.SAME_DOMAIN, "http://10.0.0.6/a", "http://10.0.0.5/sitemap.xml")
    }

    def "same-origin requires matching scheme, host, and port"() {
        expect:
        match(EnqueueStrategy.SAME_ORIGIN, "http://example.com/a", "http://example.com/sitemap.xml")
        !match(EnqueueStrategy.SAME_ORIGIN, "https://example.com/a", "http://example.com/sitemap.xml")
        !match(EnqueueStrategy.SAME_ORIGIN, "http://example.com:8080/a", "http://example.com/sitemap.xml")
    }

    def "treats a trailing-dot FQDN host as equal to the bare host across strategies"() {
        expect:
        [EnqueueStrategy.SAME_HOSTNAME, EnqueueStrategy.SAME_DOMAIN, EnqueueStrategy.SAME_ORIGIN].every {
            match(it, "http://example.com./page", "http://example.com/sitemap.xml")
        }
    }

    def "parses the Crawlee string values"() {
        expect:
        EnqueueStrategy.fromValue("same-hostname") == EnqueueStrategy.SAME_HOSTNAME
        EnqueueStrategy.fromValue("SAME_ORIGIN") == EnqueueStrategy.SAME_ORIGIN
        EnqueueStrategy.SAME_DOMAIN.value() == "same-domain"

        when:
        EnqueueStrategy.fromValue("nope")

        then:
        thrown(IllegalArgumentException)
    }
}
