package net.taptech.jcrawler.http.client

import net.taptech.jcrawler.http.HttpHeaders
import net.taptech.jcrawler.session.SessionFingerprint
import spock.lang.Specification

class BrowserHeaderGeneratorSpec extends Specification {

    BrowserHeaderGenerator gen = BrowserHeaderGenerator.defaultGenerator()
    URI url = URI.create("https://example.com/page")

    def "bundled profile table loads"() {
        expect:
        gen.profiles().size() > 50
        gen.profiles()*.browser().toSet() == ["chrome", "edge", "firefox", "safari"].toSet()
    }

    def "generation is deterministic per seed and varies across seeds"() {
        expect:
        gen.generate(Optional.empty(), url, Optional.empty(), 7).toSingleValueMap() == gen.generate(Optional.empty(), url, Optional.empty(), 7).toSingleValueMap()
        (1..50).collect { gen.pick(Optional.empty(), it).userAgent() }.toSet().size() > 1
    }

    def "chrome headers come in browser order with consistent client hints"() {
        when:
        HttpHeaders h = gen.generate(Optional.of(SessionFingerprint.of("chrome", "windows", "desktop")), url, Optional.empty(), 1)
        List<String> names = h.names().toList()

        then:
        names == ["sec-ch-ua", "sec-ch-ua-mobile", "sec-ch-ua-platform", "upgrade-insecure-requests", "user-agent", "accept",
                  "sec-fetch-site", "sec-fetch-mode", "sec-fetch-user", "sec-fetch-dest", "accept-encoding", "accept-language"]
        h.first("sec-ch-ua").get().contains("Google Chrome")
        h.first("sec-ch-ua-platform").get() == '"Windows"'
        h.first("user-agent").get().contains("Windows NT 10.0")
        h.first("user-agent").get().contains("Chrome/")
        h.first("sec-fetch-site").get() == "none"
        h.first("accept").get().startsWith("text/html,application/xhtml+xml")
    }

    def "firefox has no client hints and its own order"() {
        when:
        HttpHeaders h = gen.generate(Optional.of(SessionFingerprint.of("firefox", "linux", null)), url, Optional.empty(), 3)

        then:
        !h.contains("sec-ch-ua")
        h.names().toList() == ["user-agent", "accept", "accept-language", "accept-encoding", "upgrade-insecure-requests",
                               "sec-fetch-dest", "sec-fetch-mode", "sec-fetch-site", "sec-fetch-user", "priority"]
        h.first("user-agent").get().contains("Firefox/")
        h.first("user-agent").get().contains("Linux")
    }

    def "edge, safari and unknown browsers resolve as expected"() {
        expect:
        gen.pick(Optional.of(SessionFingerprint.of("edge", null, null)), 1).userAgent().contains("Edg/")
        gen.pick(Optional.of(SessionFingerprint.of("safari", null, "mobile")), 1).userAgent().contains("iPhone")
        gen.pick(Optional.of(SessionFingerprint.of("netscape", null, null)), 1).browser() == "chrome"
        gen.pick(Optional.empty(), 1).browser() == "chrome"
    }

    def "sec-fetch-site is derived from the referer"() {
        expect:
        BrowserHeaderGenerator.secFetchSite(url, Optional.empty()) == "none"
        BrowserHeaderGenerator.secFetchSite(url, Optional.of(URI.create("https://example.com/other"))) == "same-origin"
        BrowserHeaderGenerator.secFetchSite(url, Optional.of(URI.create("https://blog.example.com/"))) == "same-site"
        BrowserHeaderGenerator.secFetchSite(url, Optional.of(URI.create("https://other.org/"))) == "cross-site"
        gen.generate(Optional.empty(), url, Optional.of(URI.create("https://other.org/")), 1).first("referer").get() == "https://other.org/"
    }

    def "accept-encoding only lists decodable encodings"() {
        when:
        String enc = gen.generate(Optional.empty(), url, Optional.empty(), 1, ["gzip", "deflate"]).first("accept-encoding").get()

        then:
        enc == "gzip, deflate"
        !enc.contains("zstd")
        !JdkHttpClient.supportedEncodings().contains("zstd")
    }
}
