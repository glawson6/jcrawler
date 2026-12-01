package net.taptech.jcrawler.utils.html

import org.jsoup.Jsoup
import spock.lang.Specification

class LinkExtractorSpec extends Specification {

    def "extracts absolute links in document order without duplicates"() {
        given:
        def doc = Jsoup.parse('<a href="/a">A</a><a href="https://other.com/b">B</a><a href="/a">dup</a><a>none</a><a href="">empty</a>')

        expect:
        LinkExtractor.extractUrls(doc, "a", "https://example.com/x/") == ["https://example.com/a", "https://other.com/b"]
    }

    def "honours the base element"() {
        given:
        def doc = Jsoup.parse('<head><base href="https://cdn.example.com/root/"></head><a href="p">P</a>')

        expect:
        LinkExtractor.extractUrls(doc, "a", "https://example.com/") == ["https://cdn.example.com/root/p"]
    }

    def "throws for a relative link without a base URL"() {
        when:
        LinkExtractor.extractUrls(Jsoup.parse('<a href="/relative">x</a>'), "a", null)

        then:
        IllegalArgumentException e = thrown()
        e.message.contains("relative and baseUrl is not set")
    }

    def "keeps absolute links without a base URL and uses a custom selector"() {
        given:
        def doc = Jsoup.parse('<a class="x" href="https://a.com/">1</a><a href="https://b.com/">2</a>')

        expect:
        LinkExtractor.extractUrls(doc, "a.x", "") == ["https://a.com/"]
    }
}
