package net.taptech.jcrawler.http.cookies

import net.taptech.jcrawler.core.Json
import spock.lang.Specification

import java.time.Instant

class InMemoryCookieJarSpec extends Specification {

    URI site = URI.create("https://www.example.com/dir/page")

    def "parses Set-Cookie attributes"() {
        when:
        Cookie c = CookieParser.parseSetCookie('sid="abc=1"; Domain=.Example.COM; Path=/app; Expires=Wed, 21 Oct 2026 07:28:00 GMT; Max-Age=3600; Secure; HttpOnly; SameSite=Lax; Extra=x').get()

        then:
        c.key() == "sid"
        c.value() == "abc=1"
        c.domain().get() == "example.com"
        !c.hostOnly()
        c.path() == "/app"
        !c.pathIsDefault()
        c.expires().get() == Instant.parse("2026-10-21T07:28:00Z")
        c.maxAge().get() == 3600L
        c.secure()
        c.httpOnly()
        c.sameSite().get() == "lax"
        c.effectiveExpiry().get() == c.creation().plusSeconds(3600)   // Max-Age beats Expires
    }

    def "legacy date formats and invalid headers"() {
        expect:
        CookieParser.parseSetCookie("a=1; Expires=Sunday, 06-Nov-94 08:49:37 GMT").get().expires().get() == Instant.parse("1994-11-06T08:49:37Z")
        CookieParser.parseSetCookie("a=1; Expires=Sun Nov  6 08:49:37 1994").get().expires().get() == Instant.parse("1994-11-06T08:49:37Z")
        CookieParser.parseSetCookie("a=1; Expires=not-a-date").get().expires().empty
        CookieParser.parseSetCookie("novalue").empty
        CookieParser.parseSetCookie("=x").empty
        CookieParser.parseSetCookie("bad key=1").empty
        CookieParser.parseSetCookie("empty=").get().value() == ""
    }

    def "host-only cookies and default path from the request url"() {
        given:
        InMemoryCookieJar jar = new InMemoryCookieJar()

        when:
        jar.setCookie("a=1", site)
        Cookie c = jar.allCookies()[0]

        then:
        c.hostOnly()
        c.domain().get() == "www.example.com"
        c.path() == "/dir"
        c.pathIsDefault()
        jar.getCookieString(URI.create("https://www.example.com/dir/other")) == "a=1"
        jar.getCookieString(URI.create("https://www.example.com/")) == ""
        jar.getCookieString(URI.create("https://sub.www.example.com/dir/x")) == ""
    }

    def "domain cookies match subdomains, mismatches and public suffixes are rejected"() {
        given:
        InMemoryCookieJar jar = new InMemoryCookieJar()

        when:
        jar.setCookie("d=1; Domain=example.com; Path=/", site)
        jar.setCookie("x=1; Domain=other.com; Path=/", site)
        jar.setCookie("p=1; Domain=co.uk; Path=/", URI.create("https://shop.co.uk/"))
        jar.setCookie("l=1; Domain=localhost; Path=/", URI.create("http://localhost/"))

        then:
        jar.allCookies()*.key().sort() == ["d", "l"]
        jar.getCookieString(URI.create("https://deep.sub.example.com/")) == "d=1"
        jar.getCookieString(URI.create("https://example.com/")) == "d=1"
        jar.getCookieString(URI.create("https://notexample.com/")) == ""
    }

    def "secure cookies only go over https and expired cookies are pruned"() {
        given:
        InMemoryCookieJar jar = new InMemoryCookieJar()
        jar.setCookie("s=1; Secure; Path=/", site)
        jar.setCookie("e=1; Max-Age=0; Path=/", site)
        jar.setCookie("ok=1; Path=/", site)

        expect:
        jar.getCookieString(URI.create("https://www.example.com/")) == "s=1; ok=1"
        jar.getCookieString(URI.create("http://www.example.com/")) == "ok=1"

        when:
        jar.removeExpired()

        then:
        jar.allCookies()*.key().sort() == ["ok", "s"]
    }

    def "ordering is longest path first, then creation; same name+domain+path replaces but keeps creation"() {
        given:
        InMemoryCookieJar jar = new InMemoryCookieJar()
        jar.putCookie(Cookie.builder("a", "root").domain("www.example.com").hostOnly(true).path("/").creation(Instant.parse("2026-01-01T00:00:00Z")).build())
        jar.putCookie(Cookie.builder("b", "deep").domain("www.example.com").hostOnly(true).path("/dir").creation(Instant.parse("2026-01-01T00:00:02Z")).build())
        jar.putCookie(Cookie.builder("c", "old").domain("www.example.com").hostOnly(true).path("/").creation(Instant.parse("2025-01-01T00:00:00Z")).build())

        expect:
        jar.getCookieString(site) == "b=deep; c=old; a=root"

        when:
        jar.putCookie(Cookie.builder("a", "new").domain("www.example.com").hostOnly(true).path("/").creation(Instant.parse("2027-01-01T00:00:00Z")).build())

        then:
        jar.allCookies().size() == 3
        jar.allCookies().find { it.key() == "a" }.creation() == Instant.parse("2026-01-01T00:00:00Z")
        jar.getCookieString(site) == "b=deep; c=old; a=new"
    }

    def "path matching follows RFC 6265"() {
        expect:
        InMemoryCookieJar.pathMatches("/dir/page", "/dir")
        InMemoryCookieJar.pathMatches("/dir/", "/dir/")
        InMemoryCookieJar.pathMatches("/dir", "/dir")
        !InMemoryCookieJar.pathMatches("/directory", "/dir")
        InMemoryCookieJar.pathMatches("/anything", "/")
        InMemoryCookieJar.defaultPath(URI.create("https://x/")) == "/"
        InMemoryCookieJar.defaultPath(URI.create("https://x/a")) == "/"
        InMemoryCookieJar.defaultPath(URI.create("https://x/a/b/c")) == "/a/b"
    }

    def "tough-cookie v5 JSON round trip"() {
        given:
        String json = '''{
          "version": "tough-cookie@5.1.2", "storeType": "MemoryCookieStore", "rejectPublicSuffixes": true,
          "enableLooseMode": false, "allowSpecialUseDomain": true, "prefixSecurity": "silent",
          "cookies": [
            {"key":"sess","value":"xyz","expires":"2030-01-01T00:00:00.000Z","domain":"example.com","path":"/","secure":true,"httpOnly":true,
             "extensions":[],"hostOnly":false,"pathIsDefault":false,"creation":"2026-01-01T00:00:00.000Z","lastAccessed":"2026-01-01T00:00:00.000Z","sameSite":"lax"},
            {"key":"t","value":"1","domain":"www.example.com","path":"/dir","extensions":[],"hostOnly":true,"pathIsDefault":true,
             "creation":"2026-01-02T00:00:00.000Z","lastAccessed":"2026-01-02T00:00:00.000Z"}
          ]}'''

        when:
        CookieJar jar = CookieJars.fromJson(json)

        then:
        jar.allCookies().size() == 2
        jar.getCookieString(site) == "t=1; sess=xyz"

        when:
        Map<String, Object> out = jar.toJson()
        Map<String, Object> sess = out.cookies.find { it.key == "sess" }

        then:
        out.version == "tough-cookie@5.1.2"
        out.storeType == "MemoryCookieStore"
        sess.expires == "2030-01-01T00:00:00.000Z"
        sess.domain == "example.com"
        sess.hostOnly == false
        sess.secure == true
        sess.httpOnly == true
        sess.sameSite == "lax"
        sess.creation == "2026-01-01T00:00:00.000Z"
        !out.cookies.find { it.key == "t" }.containsKey("expires")
        !out.cookies.find { it.key == "t" }.containsKey("secure")
        CookieJars.fromJson(Json.stringify(out)).getCookieString(site) == "t=1; sess=xyz"
    }

    def "copies are independent"() {
        given:
        CookieJar jar = CookieJars.create()
        jar.setCookie("a=1; Path=/", site)

        when:
        CookieJar copy = jar.copy()
        copy.setCookie("b=2; Path=/", site)

        then:
        jar.allCookies()*.key() == ["a"]
        copy.allCookies()*.key() == ["a", "b"]
    }

    def "ip hosts never domain-match and unparseable Set-Cookie is ignored"() {
        given:
        InMemoryCookieJar jar = new InMemoryCookieJar()

        when:
        jar.setCookie("ip=1; Domain=0.0.1; Path=/", URI.create("http://10.0.0.1/"))
        jar.setCookie("garbage", site)
        jar.setCookie("h=1", URI.create("http://10.0.0.1/"))

        then:
        jar.allCookies()*.key() == ["h"]
        jar.getCookieString(URI.create("http://10.0.0.1/x")) == "h=1"
    }
}
