package net.taptech.jcrawler.utils.url

import java.nio.charset.StandardCharsets
import spock.lang.Specification

/** Ported from test/utils/url.test.ts and test/utils/extract-urls.test.ts. */
class UrlsSpec extends Specification {

    private static String resource(String name) {
        UrlsSpec.getResourceAsStream("/data/" + name).getText(StandardCharsets.UTF_8.name())
    }

    private static List<String> lines(String text) {
        text.trim().split(/[\r\n]+/).collect { it.trim() }
    }

    def "filterUrl drops non-http(s) schemes regardless of strategy"() {
        expect:
        !Urls.filterUrl("mailto:foo@bar.com", "http://example.com/sitemap.xml", EnqueueStrategy.ALL).allowed()
        !Urls.filterUrl("ftp://example.com/f.txt", "http://example.com/sitemap.xml", EnqueueStrategy.ALL).allowed()
        Urls.filterUrl("mailto:foo@bar.com").isEmpty()
        Urls.filterUrl("https://example.com/a").get() == "https://example.com/a"
    }

    def "filterUrl drops gracefully when the origin is not parseable"() {
        when:
        Urls.FilterResult result = Urls.filterUrl("http://example.com/a", "not-a-url", EnqueueStrategy.SAME_HOSTNAME)

        then:
        !result.allowed()
        result.reason().get() == "invalid origin URL"
    }

    def "filterUrl explains a strategy mismatch"() {
        expect:
        Urls.filterUrl("http://other.test/a", "http://example.com/", EnqueueStrategy.SAME_HOSTNAME).reason().get() ==
                "does not match enqueue strategy 'same-hostname'"
    }

    def "tryAbsoluteUrl resolves relative links"() {
        expect:
        Urls.tryAbsoluteUrl("/a/b", "https://example.com/x/y").get() == "https://example.com/a/b"
        Urls.tryAbsoluteUrl("c", "https://example.com/x/y").get() == "https://example.com/x/c"
        Urls.tryAbsoluteUrl("https://other.com/", "https://example.com/").get() == "https://other.com/"
        Urls.tryAbsoluteUrl("//cdn.example.com/f.js", "https://example.com/").get() == "https://cdn.example.com/f.js"
        Urls.tryAbsoluteUrl("/with space", "https://example.com/").get() == "https://example.com/with%20space"
        Urls.tryAbsoluteUrl("relative", "").isEmpty()
        Urls.tryAbsoluteUrl("http://[bad", "https://example.com/").isEmpty()
    }

    def "isAbsolute detects a scheme"() {
        expect:
        Urls.isAbsolute("https://x.com")
        Urls.isAbsolute("mailto:a@b.c")
        !Urls.isAbsolute("/path")
        !Urls.isAbsolute("path")
    }

    def "registrableDomain falls back to the hostname"() {
        expect:
        Urls.registrableDomain("www.example.co.uk") == "example.co.uk"
        Urls.registrableDomain("localhost") == "localhost"
        Urls.registrableDomain("10.0.0.5") == "10.0.0.5"
    }

    def "origin keeps the port"() {
        expect:
        Urls.origin(URI.create("HTTPS://Example.com:8443/p?q")) == "https://example.com:8443"
        Urls.origin(URI.create("http://example.com/")) == "http://example.com"
    }

    def "applySearchParams replaces the query and keeps the fragment"() {
        expect:
        Urls.applySearchParams("https://x.com/p?old=1#f", [a: "1", b: null]) == "https://x.com/p?a=1&b=#f"
        Urls.applySearchParams("https://x.com/p?old=1", [:]) == "https://x.com/p"
        Urls.applySearchParams("https://x.com/p", null) == "https://x.com/p"
    }

    def "extracts simple URLs"() {
        given:
        String text = resource("simple_url_list.txt")

        expect:
        Urls.extractUrls(text) == lines(text)
    }

    def "extracts unicode URLs"() {
        given:
        String text = resource("unicode_url_list.txt")

        expect:
        Urls.extractUrls(text) == lines(text)
    }

    def "extracts unicode URLs with commas"() {
        given:
        String text = resource("unicode+comma_url_list.txt")

        expect:
        Urls.extractUrls(text, Urls.URL_WITH_COMMAS_REGEX) == lines(text)
    }

    def "extracts tricky URLs"() {
        given:
        String text = resource("tricky_url_list.txt")

        expect:
        Urls.extractUrls(text) == lines(text)
    }

    def "extracts URLs with apostrophes and asterisks in the path"() {
        expect:
        Urls.extractUrls(url) == [url]

        where:
        url << ["https://www.zillow.com/homedetails/141-O'Canoe-Pl-Hertford-NC-27944/74398007_zpid/",
                "https://example.com/path*star/end"]
    }

    def "extracts URLs with internationalized top-level domains"() {
        given:
        List<String> urls = ["https://пример.рф/путь", "https://xn--e1afmkfd.xn--p1ai/path", "https://例子.中国/",
                             "https://उदाहरण.भारत/page", "https://test.みんな/"]

        expect:
        Urls.extractUrls(urls.join(" ")) == urls
        Urls.extractUrls(urls.join(" "), Urls.URL_WITH_COMMAS_REGEX) == urls
    }

    def "does not extend an ASCII top-level domain into adjacent non-Latin text"() {
        given:
        String text = "詳細はhttps://example.comをご覧ください 请访问https://www.google.com获取更多信息"

        expect:
        Urls.extractUrls(text) == ["https://example.com", "https://www.google.com"]
        Urls.extractUrls(text, Urls.URL_WITH_COMMAS_REGEX) == ["https://example.com", "https://www.google.com"]
    }

    def "does not extract invalid URLs"() {
        expect:
        Urls.extractUrls(resource("invalid_url_list.txt")) == ["http://www.foo.bar"]
    }

    def "extracts URLs from JSON and CSV"() {
        given:
        List<String> urls = lines(resource("simple_url_list.txt"))
        String csv = urls.collect { ["ABC", 233, it, "."].join(",") }.join("\n")
        String json = '{"one":[{"http":"' + urls.join("\\n") + '"}],"two":[' + urls.collect { '{"num":123,"url":"' + it + '"}' }.join(",") + ']}'

        expect:
        Urls.extractUrls(csv) == urls
        Urls.extractUrls(json) == urls + urls
    }

    def "extracts URLs embedded in text"() {
        given:
        List<String> urls = lines(resource("tricky_url_list.txt"))
        String text = urls.collect { "lorem ipsum " + it + " dolor" }.join(" sit amet\n")

        expect:
        Urls.extractUrls(text) == urls
    }
}
