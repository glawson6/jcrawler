package net.taptech.jcrawler.utils.glob

import spock.lang.Specification

class UrlGlobSpec extends Specification {

    def "matches minimatch-style globs case-insensitively"() {
        expect:
        UrlGlob.matches(glob, url) == expected

        where:
        glob                                   | url                                        | expected
        "https://crawlee.dev/**"               | "https://crawlee.dev/docs/intro"           | true
        "https://crawlee.dev/**"               | "https://CRAWLEE.dev/"                     | true
        "https://crawlee.dev/**"               | "https://apify.com/"                       | false
        "https://crawlee.dev/*"                | "https://crawlee.dev/docs"                 | true
        "https://crawlee.dev/*"                | "https://crawlee.dev/docs/intro"           | false
        "https://crawlee.dev/docs/?"           | "https://crawlee.dev/docs/a"               | true
        "https://crawlee.dev/docs/?"           | "https://crawlee.dev/docs/ab"              | false
        "https://crawlee.dev/{docs,api}/**"    | "https://crawlee.dev/api/core"             | true
        "https://crawlee.dev/{docs,api}/**"    | "https://crawlee.dev/blog/x"               | false
        "https://crawlee.dev/[abc]*"           | "https://crawlee.dev/apple"                | true
        "https://crawlee.dev/[!abc]*"          | "https://crawlee.dev/apple"                | false
        "https://crawlee.dev/a.b"              | "https://crawlee.dev/axb"                  | false
        "https://crawlee.dev/a\\*b"            | "https://crawlee.dev/a*b"                  | true
        "**/*.html"                            | "https://crawlee.dev/x/y.html"             | true
        "http*://example.com/**"               | "https://example.com/?q=1"                 | true
    }

    def "rejects an empty glob"() {
        when:
        UrlGlob.compile("   ")

        then:
        IllegalArgumentException e = thrown()
        e.message.contains("non-empty")
    }
}
