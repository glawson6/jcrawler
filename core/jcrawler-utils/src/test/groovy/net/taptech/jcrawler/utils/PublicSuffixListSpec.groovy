package net.taptech.jcrawler.utils

import spock.lang.Specification

class PublicSuffixListSpec extends Specification {

    def "resolves registrable domains"() {
        expect:
        PublicSuffixList.bundled().registrableDomain(host) == Optional.ofNullable(expected)

        where:
        host                     | expected
        "www.example.com"        | "example.com"
        "example.com"            | "example.com"
        "a.b.example.co.uk"      | "example.co.uk"
        "example.co.uk"          | "example.co.uk"
        "co.uk"                  | null
        "localhost"              | null
        "10.0.0.5"               | null
        "foo.github.io"          | "foo.github.io"
        "www.example.com."       | "example.com"
        "EXAMPLE.COM"            | "example.com"
    }

    def "resolves public suffixes including wildcard and exception rules"() {
        expect:
        PublicSuffixList.bundled().publicSuffix("www.example.co.uk") == Optional.of("co.uk")
        PublicSuffixList.bundled().publicSuffix("foo.bar.ck") == Optional.of("bar.ck")
        PublicSuffixList.bundled().publicSuffix("www.ck") == Optional.of("ck")
        PublicSuffixList.bundled().publicSuffix("some.unknowntld") == Optional.of("unknowntld")
    }
}
