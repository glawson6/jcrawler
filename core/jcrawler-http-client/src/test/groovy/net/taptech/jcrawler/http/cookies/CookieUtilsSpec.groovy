package net.taptech.jcrawler.http.cookies

import net.taptech.jcrawler.http.HttpHeaders
import net.taptech.jcrawler.http.HttpResponse
import spock.lang.Specification

import java.time.Duration
import java.time.Instant

class CookieUtilsSpec extends Specification {

    URI url = URI.create("https://example.com/path")

    def "cookies are extracted from all Set-Cookie headers; a malformed one throws"() {
        given:
        HttpHeaders h = new HttpHeaders().add("Set-Cookie", "a=1").add("set-cookie", "b=2; Path=/x")

        expect:
        CookieUtils.getCookiesFromResponse(HttpResponse.of(200, h, new byte[0], url))*.key() == ["a", "b"]

        when:
        CookieUtils.getCookiesFromResponse(HttpResponse.of(200, new HttpHeaders().add("Set-Cookie", "nonsense"), new byte[0], url))

        then:
        thrown(CookieParseException)
    }

    def "mergeCookies: later values win, malformed fragments skipped, similar keys warned"() {
        expect:
        CookieUtils.mergeCookies(url, ["a=1; b=2", "", "b=3;c=4", "garbage ; d=5"]) == "a=1; b=3; c=4; d=5"
        CookieUtils.mergeCookies(url, ["Foo=1", "foo=2"]).split("; ").toList().sort() == ["Foo=1", "foo=2"]
        CookieUtils.mergeCookies(url, []) == ""
    }

    def "cookieStringToCookies parses request header fragments"() {
        expect:
        CookieUtils.cookieStringToCookies("a=1; b=2;  c=3")*.cookieString() == ["a=1", "b=2", "c=3"]
        CookieUtils.cookieStringToCookies(null).empty
    }

    def "browser cookie conversion both ways"() {
        given:
        Cookie c = Cookie.builder("k", "v").domain("example.com").hostOnly(false).path("/p").secure(true).httpOnly(true)
                .expires(Instant.ofEpochSecond(2000000000)).sameSite("strict").build()

        when:
        BrowserCookie bc = CookieUtils.toBrowserCookie(c)

        then:
        bc.name() == "k"
        bc.domain().get() == ".example.com"
        bc.path().get() == "/p"
        bc.expires().get() == 2000000000.0d
        bc.secure()
        bc.httpOnly()
        bc.sameSite().get() == "strict"

        when:
        Cookie back = CookieUtils.fromBrowserCookie(bc, Optional.empty())

        then:
        back.domain().get() == "example.com"
        !back.hostOnly()
        back.expires().get() == Instant.ofEpochSecond(2000000000)
        back.path() == "/p"
        back.secure()
        back.sameSite().get() == "strict"
    }

    def "host-only cookies keep a dot-less domain and session cookies get the fallback max age"() {
        given:
        Cookie hostOnly = Cookie.builder("k", "v").domain("example.com").hostOnly(true).path("/").build()

        expect:
        CookieUtils.toBrowserCookie(hostOnly).domain().get() == "example.com"
        CookieUtils.toBrowserCookie(hostOnly).expires().empty

        when:
        BrowserCookie session = new BrowserCookie("s", "1", Optional.of("example.com"), Optional.of("/"), Optional.empty(), false, false, Optional.empty())
        Cookie withMaxAge = CookieUtils.fromBrowserCookie(session, Optional.of(Duration.ofSeconds(3000)))
        Cookie without = CookieUtils.fromBrowserCookie(session, Optional.empty())

        then:
        withMaxAge.hostOnly()
        withMaxAge.expires().get().isAfter(Instant.now().plusSeconds(2990))
        without.expires().empty
    }
}
