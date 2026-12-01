package net.taptech.jcrawler.http.client

import net.taptech.jcrawler.http.HttpHeaders
import net.taptech.jcrawler.http.HttpResponse
import spock.lang.Specification

import java.nio.charset.StandardCharsets

class ContentTypesSpec extends Specification {

    static HttpResponse response(String contentType, String url) {
        HttpHeaders h = new HttpHeaders()
        if (contentType != null) {
            h.set("Content-Type", contentType)
        }
        HttpResponse.of(200, h, new byte[0], URI.create(url))
    }

    def "parses the header, guesses from the extension, falls back to octet-stream"() {
        expect:
        ContentTypes.parse(response("Text/HTML; charset=ISO-8859-2", "https://x/a")).type() == "text/html"
        ContentTypes.parse(response("text/html; charset=\"utf-8\"", "https://x/a")).charset().get() == StandardCharsets.UTF_8
        ContentTypes.parse(response("text/html; charset=ISO-8859-2", "https://x/a")).charsetName().get() == "iso-8859-2"
        ContentTypes.parse(response(null, "https://x/doc.JSON")).type() == "application/json"
        ContentTypes.parse(response("garbage", "https://x/page.htm?x=1")).type() == "text/html"
        ContentTypes.parse(response(null, "https://x/noext")).type() == "application/octet-stream"
        ContentTypes.parse(response(null, "https://x/")).type() == "application/octet-stream"
    }

    def "unknown charset names are kept as names without a Charset"() {
        when:
        ContentType ct = ContentTypes.parseHeader("text/html; charset=bogus-xyz").get()

        then:
        ct.charset().empty
        ct.charsetName().get() == "bogus-xyz"
    }

    def "supported mime check honours wildcards"() {
        expect:
        ContentTypes.isSupported("text/html", ["text/html"] as Set)
        ContentTypes.isSupported("application/pdf", ["*/*"] as Set)
        ContentTypes.isSupported("image/png", ["image/*"] as Set)
        !ContentTypes.isSupported("image/png", ["text/html", "application/json"] as Set)
    }

    def "type classification"() {
        expect:
        ContentType.of("application/xhtml+xml").isHtmlOrXml()
        ContentType.of("application/rss+xml").isHtmlOrXml()
        ContentType.of("application/ld+json").isJson()
        !ContentType.of("image/png").isText()
    }
}
