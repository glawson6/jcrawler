package net.taptech.jcrawler.basic.crawler

import net.taptech.jcrawler.http.HttpClient
import net.taptech.jcrawler.http.HttpRequestSpec
import net.taptech.jcrawler.http.HttpResponse
import net.taptech.jcrawler.http.RedirectMode
import net.taptech.jcrawler.http.SendOptions
import net.taptech.jcrawler.http.cookies.CookieJar
import net.taptech.jcrawler.request.HttpMethod
import net.taptech.jcrawler.request.Request
import net.taptech.jcrawler.request.RequestOptions
import net.taptech.jcrawler.session.Session
import spock.lang.Specification

import java.nio.charset.StandardCharsets
import java.time.Duration

/** Ported from test/core/process-http-request-options.test.ts and send-request behaviour. */
class SendRequestsSpec extends Specification {

    CookieJar sessionJar = Mock(CookieJar)
    Session session = Mock(Session) { cookieJar() >> sessionJar; id() >> "s" }
    HttpRequestSpec captured
    SendOptions capturedOptions
    HttpClient client = { HttpRequestSpec r, SendOptions o -> captured = r; capturedOptions = o; HttpResponse.of(200, null, new byte[0], r.url()) } as HttpClient

    Request origin = Request.of(RequestOptions.builder("https://a.com/p?x=1").method(HttpMethod.POST).payload("orig")
            .header("X-A", "a").header("Accept", "text/html").build())

    def "defaults come from the crawling request"() {
        when:
        SendRequests.create(client, origin, session).send(SendRequestOverrides.none(), SendOptions.none())

        then:
        captured.url().toString() == "https://a.com/p?x=1"
        captured.method() == HttpMethod.POST
        captured.headers().first("x-a").get() == "a"
        new String(captured.body().get().open().readAllBytes(), StandardCharsets.UTF_8) == "orig"
        captured.redirect() == RedirectMode.FOLLOW
        capturedOptions.session().get().is(session)
        capturedOptions.cookieJar().get().is(sessionJar)
    }

    def "overrides: url, method, merged headers, searchParams, json body, basic auth, manual redirects"() {
        given:
        SendRequestOverrides o = SendRequestOverrides.builder().url("https://b.com/q").method(HttpMethod.PUT)
                .header("x-a", "b").header("X-New", "n").searchParam("y", "2 3").json([k: "v"])
                .username("u").password("p").followRedirect(false).timeout(Duration.ofSeconds(3)).proxyUrl("http://proxy:8080").build()

        when:
        SendRequests.create(client, origin, session).send(o, SendOptions.none())

        then:
        captured.url().toString() == "https://b.com/q?y=2+3"
        captured.method() == HttpMethod.PUT
        captured.headers().first("x-a").get() == "b"
        captured.headers().first("x-new").get() == "n"
        captured.headers().first("content-type").get() == "application/json"
        captured.headers().first("authorization").get() == "Basic " + "u:p".bytes.encodeBase64()
        new String(captured.body().get().open().readAllBytes(), StandardCharsets.UTF_8) == '{"k":"v"}'
        captured.redirect() == RedirectMode.MANUAL
        capturedOptions.timeout().get() == Duration.ofSeconds(3)
        capturedOptions.proxyUrl().get() == "http://proxy:8080"
    }

    def "form bodies are url-encoded; explicit SendOptions beat overrides for jar, proxy and timeout"() {
        given:
        CookieJar other = Mock(CookieJar)
        SendRequestOverrides o = SendRequestOverrides.builder().form([a: "1", b: "x y"]).proxyUrl("http://o").timeout(Duration.ofSeconds(1)).build()
        SendOptions explicit = SendOptions.builder().cookieJar(other).proxyUrl("http://explicit").timeout(Duration.ofSeconds(9)).build()

        when:
        SendRequests.create(client, origin, session).send(o, explicit)

        then:
        new String(captured.body().get().open().readAllBytes(), StandardCharsets.UTF_8) == "a=1&b=x+y"
        captured.headers().first("content-type").get() == "application/x-www-form-urlencoded"
        capturedOptions.cookieJar().get().is(other)
        capturedOptions.proxyUrl().get() == "http://explicit"
        capturedOptions.timeout().get() == Duration.ofSeconds(9)
    }

    def "only one body kind is allowed"() {
        when:
        SendRequestOverrides.builder().body("x").json([:]).build()

        then:
        thrown(IllegalArgumentException)
    }
}
