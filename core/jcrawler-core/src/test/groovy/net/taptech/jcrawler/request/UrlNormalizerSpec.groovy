package net.taptech.jcrawler.request

import spock.lang.Specification

/**
 * Vectors derived from the verified @apify/utilities normalizeUrl implementation.
 */
class UrlNormalizerSpec extends Specification {

    def "normalizes like @apify/utilities normalizeUrl"() {
        expect:
        UrlNormalizer.normalize(input, false).orElse(null) == expected

        where:
        input                                                          | expected
        "HTTP://WWW.Example.COM/Path/?b=2&utm_source=x&a=1#frag"       | "http://www.example.com/Path?a=1&b=2"
        "  https://example.com/  "                                     | "https://example.com"
        "https://example.com/"                                         | "https://example.com"
        "https://example.com/a//"                                      | "https://example.com/a/"
        "https://user:pw@Example.com:443/x?utm_campaign=1&z=9&a=1&a=0" | "https://example.com/x?a=1&a=0&z=9"
        "http://example.com:8080/p?q"                                  | "http://example.com:8080/p?q="
        "http://example.com/p?"                                        | "http://example.com/p"
        "http://example.com/p?a=1&UTM_x=2"                             | "http://example.com/p?UTM_x=2&a=1"
        "http://example.com/p?a=%20b+c&d=1"                            | "http://example.com/p?a=+b+c&d=1"
        "not a url"                                                    | null
        ""                                                             | null
    }

    def "fragment is kept only on request"() {
        expect:
        UrlNormalizer.normalize("https://example.com/p#frag", true).get() == "https://example.com/p#frag"
        UrlNormalizer.normalize("https://example.com/p#", true).get() == "https://example.com/p"
        UrlNormalizer.normalize("https://example.com/p#frag", false).get() == "https://example.com/p"
    }
}
