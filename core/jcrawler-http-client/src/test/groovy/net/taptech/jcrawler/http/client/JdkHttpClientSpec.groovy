package net.taptech.jcrawler.http.client

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.core.WireMockConfiguration
import net.taptech.jcrawler.core.CancellationToken
import net.taptech.jcrawler.core.TimeBudget
import net.taptech.jcrawler.http.BodySource
import net.taptech.jcrawler.http.HttpRequestSpec
import net.taptech.jcrawler.http.HttpResponse
import net.taptech.jcrawler.http.SendOptions
import net.taptech.jcrawler.request.HttpMethod
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration
import java.util.zip.Deflater
import java.util.zip.GZIPOutputStream

import static com.github.tomakehurst.wiremock.client.WireMock.*

@Timeout(60)
class JdkHttpClientSpec extends Specification {

    @Shared
    WireMockServer server = new WireMockServer(WireMockConfiguration.options().dynamicPort().gzipDisabled(true))

    def setupSpec() {
        server.start()
    }

    def cleanupSpec() {
        server.stop()
    }

    def setup() {
        server.resetAll()
    }

    String url(String path) {
        "http://localhost:${server.port()}${path}"
    }

    static byte[] gzip(String s) {
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        new GZIPOutputStream(out).withStream { it.write(s.bytes) }
        out.toByteArray()
    }

    static byte[] deflate(String s, boolean raw) {
        Deflater d = new Deflater(Deflater.DEFAULT_COMPRESSION, raw)
        d.setInput(s.bytes)
        d.finish()
        byte[] buf = new byte[1024]
        int n = d.deflate(buf)
        Arrays.copyOf(buf, n)
    }

    def "GET returns status, headers, final url and body"() {
        given:
        server.stubFor(get(urlEqualTo("/hello")).willReturn(aResponse().withStatus(200).withHeader("Content-Type", "text/plain").withBody("hi there")))
        JdkHttpClient client = new JdkHttpClient()

        when:
        HttpResponse r = client.send(HttpRequestSpec.builder(url("/hello")).build(), SendOptions.none())

        then:
        r.status() == 200
        r.statusText() == "OK"
        r.text() == "hi there"
        r.url().toString() == url("/hello")
        r.contentTypeHeader().get() == "text/plain"
    }

    def "POST sends the body and browser-like headers without overriding explicit ones"() {
        given:
        server.stubFor(post(urlEqualTo("/echo")).willReturn(aResponse().withStatus(201).withBody("created")))
        JdkHttpClient client = new JdkHttpClient()

        when:
        HttpResponse r = client.send(HttpRequestSpec.builder(url("/echo")).method(HttpMethod.POST)
                .header("Content-Type", "application/json").header("Accept", "application/json").body(BodySource.of('{"a":1}')).build(), SendOptions.none())

        then:
        r.status() == 201
        server.verify(postRequestedFor(urlEqualTo("/echo"))
                .withRequestBody(equalTo('{"a":1}'))
                .withHeader("Content-Type", equalTo("application/json"))
                .withHeader("Accept", equalTo("application/json"))
                .withHeader("User-Agent", containing("Mozilla/5.0"))
                .withHeader("Accept-Language", matching(".+")))
    }

    def "browser headers can be switched off"() {
        given:
        server.stubFor(get(urlEqualTo("/plain")).willReturn(aResponse().withBody("x")))
        JdkHttpClient client = new JdkHttpClient(JdkHttpClient.Options.builder().generateBrowserHeaders(false).build())

        when:
        client.send(HttpRequestSpec.builder(url("/plain")).build(), SendOptions.none()).bytes()

        then:
        server.verify(getRequestedFor(urlEqualTo("/plain")).withoutHeader("sec-ch-ua").withHeader("Accept-Encoding", containing("gzip")))
    }

    def "gzip and deflate bodies are decoded transparently"() {
        given:
        server.stubFor(get(urlEqualTo("/gz")).willReturn(aResponse().withHeader("Content-Encoding", "gzip").withBody(gzip("gzipped body"))))
        server.stubFor(get(urlEqualTo("/df")).willReturn(aResponse().withHeader("Content-Encoding", "deflate").withBody(deflate("zlib body", false))))
        server.stubFor(get(urlEqualTo("/raw")).willReturn(aResponse().withHeader("Content-Encoding", "deflate").withBody(deflate("raw body", true))))
        JdkHttpClient client = new JdkHttpClient()

        expect:
        client.send(HttpRequestSpec.builder(url("/gz")).build(), SendOptions.none()).text() == "gzipped body"
        client.send(HttpRequestSpec.builder(url("/df")).build(), SendOptions.none()).text() == "zlib body"
        client.send(HttpRequestSpec.builder(url("/raw")).build(), SendOptions.none()).text() == "raw body"

        and: "decoded responses no longer claim an encoding"
        !client.send(HttpRequestSpec.builder(url("/gz")).build(), SendOptions.none()).headers().contains("content-encoding")
    }

    def "multiple Set-Cookie headers are preserved and stored"() {
        given:
        server.stubFor(get(urlEqualTo("/cookies")).willReturn(aResponse()
                .withHeader("Set-Cookie", "a=1; Path=/")
                .withHeader("Set-Cookie", "b=2; Path=/; HttpOnly")
                .withBody("ok")))
        JdkHttpClient client = new JdkHttpClient()
        def jar = net.taptech.jcrawler.http.cookies.CookieJars.create()

        when:
        HttpResponse r = client.send(HttpRequestSpec.builder(url("/cookies")).build(), SendOptions.builder().cookieJar(jar).build())

        then:
        r.headers().all("set-cookie").size() == 2
        jar.getCookieString(URI.create(url("/"))) == "a=1; b=2"
    }

    def "follows redirects through the template"() {
        given:
        server.stubFor(get(urlEqualTo("/r1")).willReturn(aResponse().withStatus(302).withHeader("Location", "/r2")))
        server.stubFor(get(urlEqualTo("/r2")).willReturn(aResponse().withBody("end")))

        when:
        HttpResponse r = new JdkHttpClient().send(HttpRequestSpec.builder(url("/r1")).build(), SendOptions.none())

        then:
        r.status() == 200
        r.text() == "end"
        r.url().path == "/r2"
    }

    def "timeout from SendOptions aborts a slow response"() {
        given:
        server.stubFor(get(urlEqualTo("/slow")).willReturn(aResponse().withFixedDelay(3000).withBody("late")))
        JdkHttpClient client = new JdkHttpClient()

        when:
        long start = System.nanoTime()
        client.send(HttpRequestSpec.builder(url("/slow")).build(), SendOptions.builder().timeout(Duration.ofMillis(300)).build())

        then:
        thrown(IOException)
        (System.nanoTime() - start) / 1_000_000 < 2000
    }

    def "a budget-derived timeout is honoured"() {
        given:
        server.stubFor(get(urlEqualTo("/slow2")).willReturn(aResponse().withFixedDelay(3000).withBody("late")))

        when:
        long start = System.nanoTime()
        new JdkHttpClient().send(HttpRequestSpec.builder(url("/slow2")).build(), SendOptions.builder().budget(TimeBudget.of(Duration.ofMillis(300))).build())

        then:
        thrown(IOException)
        (System.nanoTime() - start) / 1_000_000 < 2000
    }

    def "cancelling the token aborts an in-flight exchange promptly"() {
        given:
        server.stubFor(get(urlEqualTo("/hang")).willReturn(aResponse().withFixedDelay(10000).withBody("late")))
        CancellationToken token = CancellationToken.create()
        Thread.start { Thread.sleep(200); token.cancel("user cancelled") }

        when:
        long start = System.nanoTime()
        new JdkHttpClient().send(HttpRequestSpec.builder(url("/hang")).build(), SendOptions.builder().cancel(token).build())

        then:
        IOException e = thrown()
        e.message.contains("cancel")
        (System.nanoTime() - start) / 1_000_000 < 2000
    }

    def "an already cancelled token fails fast"() {
        given:
        CancellationToken token = CancellationToken.create()
        token.cancel("early")

        when:
        new JdkHttpClient().send(HttpRequestSpec.builder(url("/x")).build(), SendOptions.builder().cancel(token).build())

        then:
        thrown(net.taptech.jcrawler.errors.CancelledException)
    }

    def "engine clients are cached per proxy and TLS setting"() {
        given:
        server.stubFor(get(urlEqualTo("/p")).willReturn(aResponse().withBody("x")))
        JdkHttpClient client = new JdkHttpClient()

        when:
        client.send(HttpRequestSpec.builder(url("/p")).build(), SendOptions.none()).bytes()
        client.send(HttpRequestSpec.builder(url("/p")).build(), SendOptions.none()).bytes()

        then:
        client.cachedClientCount() == 1

        when: "two different proxies pointing at the server itself (it answers anything on the path)"
        client.send(HttpRequestSpec.builder(url("/p")).build(), SendOptions.builder().proxyUrl("http://user:pw@localhost:${server.port()}").build()).bytes()
        client.send(HttpRequestSpec.builder(url("/p")).build(), SendOptions.builder().proxyUrl("http://localhost:${server.port()}").build()).bytes()
        client.send(HttpRequestSpec.builder(url("/p")).build(), SendOptions.builder().ignoreTlsErrors(true).build()).bytes()

        then:
        client.cachedClientCount() == 4
    }

    def "a prebuilt JDK client is used as-is"() {
        given:
        server.stubFor(get(urlEqualTo("/pre")).willReturn(aResponse().withBody("pre")))
        java.net.http.HttpClient jdk = java.net.http.HttpClient.newBuilder().build()
        JdkHttpClient client = new JdkHttpClient(jdk)

        expect:
        client.send(HttpRequestSpec.builder(url("/pre")).build(), SendOptions.builder().proxyUrl("http://ignored:9").build()).text() == "pre"
        client.cachedClientCount() == 0
    }

    def "restricted headers are skipped instead of failing the request"() {
        given:
        server.stubFor(get(urlEqualTo("/restricted")).willReturn(aResponse().withBody("ok")))

        when:
        HttpResponse r = new JdkHttpClient().send(HttpRequestSpec.builder(url("/restricted"))
                .header("Connection", "close").header("Content-Length", "99").header("Expect", "100-continue").build(), SendOptions.none())

        then:
        r.text() == "ok"
    }

    def "status 204 has an empty body"() {
        given:
        server.stubFor(get(urlEqualTo("/nc")).willReturn(aResponse().withStatus(204)))

        expect:
        new JdkHttpClient().send(HttpRequestSpec.builder(url("/nc")).build(), SendOptions.none()).bytes().length == 0
    }
}
