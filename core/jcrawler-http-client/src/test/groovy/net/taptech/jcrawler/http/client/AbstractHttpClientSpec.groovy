package net.taptech.jcrawler.http.client

import net.taptech.jcrawler.core.CancellationToken
import net.taptech.jcrawler.errors.CancelledException
import net.taptech.jcrawler.http.BodySource
import net.taptech.jcrawler.http.HttpHeaders
import net.taptech.jcrawler.http.HttpRequestSpec
import net.taptech.jcrawler.http.HttpResponse
import net.taptech.jcrawler.http.RedirectMode
import net.taptech.jcrawler.http.SendOptions
import net.taptech.jcrawler.http.cookies.CookieJar
import net.taptech.jcrawler.http.cookies.CookieJars
import net.taptech.jcrawler.request.HttpMethod
import spock.lang.Specification

/**
 * Ported from test/core/base-http-client.test.ts (redirect and cookie semantics) using a scripted fetch.
 */
class AbstractHttpClientSpec extends Specification {

    static class Hop {
        int status
        Map<String, List<String>> headers = [:]
        String body = ""
    }

    /** Client whose fetch answers from a queue of scripted hops and records every request it saw. */
    static class ScriptedClient extends AbstractHttpClient {
        List<Hop> hops = []
        List<HttpRequestSpec> seen = []
        List<FetchOptions> seenOptions = []
        Closure afterFetch = null

        @Override
        protected HttpResponse fetch(HttpRequestSpec request, FetchOptions options) {
            seen << request
            seenOptions << options
            Hop hop = hops.remove(0)
            HttpHeaders h = HttpHeaders.ofMultimap(hop.headers)
            HttpResponse r = HttpResponse.of(hop.status, h, hop.body.bytes, request.url())
            if (afterFetch != null) {
                afterFetch.call()
            }
            return r
        }
    }

    static Hop redirect(int status, String location) {
        new Hop(status: status, headers: [location: [location]])
    }

    static Hop ok(String body = "ok") {
        new Hop(status: 200, body: body)
    }

    def "follows redirects and reports the final url"() {
        given:
        ScriptedClient c = new ScriptedClient(hops: [redirect(302, "/b"), redirect(301, "https://example.com/c"), ok("done")])

        when:
        HttpResponse r = c.send(HttpRequestSpec.builder("https://example.com/a").build(), SendOptions.none())

        then:
        r.status() == 200
        r.text() == "done"
        r.url().toString() == "https://example.com/c"
        c.seen*.url()*.toString() == ["https://example.com/a", "https://example.com/b", "https://example.com/c"]
    }

    def "redirect method table: #status after #method becomes #expected"() {
        given:
        ScriptedClient c = new ScriptedClient(hops: [redirect(status, "/next"), ok()])
        HttpRequestSpec req = HttpRequestSpec.builder("https://example.com/a").method(method).body(BodySource.of("payload")).build()

        when:
        c.send(req, SendOptions.none())

        then:
        c.seen[1].method() == expected
        c.seen[1].body().isPresent() == keepsBody

        where:
        status | method          || expected        | keepsBody
        301    | HttpMethod.POST || HttpMethod.GET  | false
        302    | HttpMethod.POST || HttpMethod.GET  | false
        303    | HttpMethod.POST || HttpMethod.GET  | false
        303    | HttpMethod.PUT  || HttpMethod.GET  | false
        303    | HttpMethod.HEAD || HttpMethod.HEAD | true
        307    | HttpMethod.POST || HttpMethod.POST | true
        308    | HttpMethod.POST || HttpMethod.POST | true
        301    | HttpMethod.PUT  || HttpMethod.PUT  | true
    }

    def "too many redirects throws after 10 hops"() {
        given:
        ScriptedClient c = new ScriptedClient(hops: (1..12).collect { redirect(302, "/loop") })

        when:
        c.send(HttpRequestSpec.builder("https://example.com/a").build(), SendOptions.none())

        then:
        IOException e = thrown()
        e.message.contains("Too many redirects")
    }

    def "cross-origin redirects drop credentials, same-origin keeps them"() {
        given:
        ScriptedClient c = new ScriptedClient(hops: [redirect(302, "/same"), redirect(302, "https://other.example.org/x"), ok()])
        HttpRequestSpec req = HttpRequestSpec.builder("https://example.com/a")
                .header("Authorization", "Bearer t").header("Proxy-Authorization", "x").header("Cookie", "a=1").header("X-Keep", "1").build()

        when:
        c.send(req, SendOptions.none())

        then:
        c.seen[1].headers().first("authorization").present
        c.seen[1].headers().first("cookie").get() == "a=1"
        !c.seen[2].headers().contains("authorization")
        !c.seen[2].headers().contains("proxy-authorization")
        !c.seen[2].headers().contains("cookie")
        c.seen[2].headers().first("x-keep").get() == "1"
    }

    def "MANUAL returns the redirect response, ERROR throws"() {
        given:
        ScriptedClient c = new ScriptedClient(hops: [redirect(302, "/b")])

        when:
        HttpResponse r = c.send(HttpRequestSpec.builder("https://example.com/a").redirect(RedirectMode.MANUAL).build(), SendOptions.none())

        then:
        r.status() == 302
        r.headers().first("location").get() == "/b"

        when:
        c.hops = [redirect(302, "/b")]
        c.send(HttpRequestSpec.builder("https://example.com/a").redirect(RedirectMode.ERROR).build(), SendOptions.none())

        then:
        thrown(IllegalStateException)
    }

    def "Set-Cookie is saved into the jar on every hop and jar cookies are sent on later hops"() {
        given:
        ScriptedClient c = new ScriptedClient(hops: [
                new Hop(status: 302, headers: [location: ["/b"], "set-cookie": ["first=1; Path=/"]]),
                new Hop(status: 302, headers: [location: ["/c"], "set-cookie": ["second=2; Path=/"]]),
                ok()])
        CookieJar jar = CookieJars.create()

        when:
        c.send(HttpRequestSpec.builder("https://example.com/a").build(), SendOptions.builder().cookieJar(jar).build())

        then:
        !c.seen[0].headers().contains("cookie")
        c.seen[1].headers().first("cookie").get() == "first=1"
        c.seen[2].headers().first("cookie").get() == "first=1; second=2"
        jar.allCookies()*.key().sort() == ["first", "second"]
    }

    def "a Cookie header on the request is merged for the hop but never persisted into the jar"() {
        given:
        ScriptedClient c = new ScriptedClient(hops: [ok()])
        CookieJar jar = CookieJars.create()
        jar.setCookie("fromjar=1", URI.create("https://example.com/"))

        when:
        c.send(HttpRequestSpec.builder("https://example.com/a").header("Cookie", "hdr=2").build(), SendOptions.builder().cookieJar(jar).build())

        then:
        c.seen[0].headers().first("cookie").get().split("; ").toList().sort() == ["fromjar=1", "hdr=2"]
        jar.allCookies()*.key() == ["fromjar"]
    }

    def "fetch always receives MANUAL redirect mode and the resolved fetch options"() {
        given:
        ScriptedClient c = new ScriptedClient(hops: [ok()])

        when:
        c.send(HttpRequestSpec.builder("https://example.com/a").build(), SendOptions.builder().proxyUrl("http://proxy:8080").ignoreTlsErrors(true).build())

        then:
        c.seen[0].redirect() == RedirectMode.MANUAL
        c.seenOptions[0].proxyUrl().get() == "http://proxy:8080"
        c.seenOptions[0].ignoreTlsErrors()
    }

    def "a cancelled token stops the chain between hops"() {
        given:
        CancellationToken token = CancellationToken.create()
        ScriptedClient c = new ScriptedClient(hops: [redirect(302, "/b"), ok()], afterFetch: { token.cancel("stop") })

        when:
        c.send(HttpRequestSpec.builder("https://example.com/a").build(), SendOptions.builder().cancel(token).build())

        then:
        thrown(CancelledException)
        c.seen.size() == 1
    }

    def "relative Location with spaces is resolved against the response url"() {
        expect:
        AbstractHttpClient.resolveLocation(URI.create("https://example.com/dir/page"), "../x y?q=1").toString() == "https://example.com/x%20y?q=1"
    }
}
