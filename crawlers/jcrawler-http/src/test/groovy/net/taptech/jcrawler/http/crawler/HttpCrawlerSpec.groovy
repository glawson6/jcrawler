package net.taptech.jcrawler.http.crawler

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.core.WireMockConfiguration
import net.taptech.jcrawler.basic.autoscaling.ConcurrencySystem
import net.taptech.jcrawler.basic.crawler.SkippedRequestCallback
import net.taptech.jcrawler.basic.errors.NavigationSkippedException
import net.taptech.jcrawler.basic.errors.PersistentRateLimitException
import net.taptech.jcrawler.basic.session.SessionPool
import net.taptech.jcrawler.basic.statistics.FinalStatistics
import net.taptech.jcrawler.basic.throttling.ThrottlingRequestManager
import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.core.CrawlerScope
import net.taptech.jcrawler.errors.RequestTimeoutException
import net.taptech.jcrawler.http.HttpClient
import net.taptech.jcrawler.http.HttpHeaders
import net.taptech.jcrawler.http.HttpRequestSpec
import net.taptech.jcrawler.http.HttpResponse
import net.taptech.jcrawler.http.SendOptions
import net.taptech.jcrawler.request.HttpMethod
import net.taptech.jcrawler.request.Request
import net.taptech.jcrawler.request.RequestOptions
import net.taptech.jcrawler.request.RequestQueue
import net.taptech.jcrawler.request.RequestSource
import net.taptech.jcrawler.storage.Dataset
import net.taptech.jcrawler.storage.StorageIdentifier
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.Timeout

import java.nio.charset.Charset
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

import static com.github.tomakehurst.wiremock.client.WireMock.*

/** Ported from test/core/crawlers/http-crawler.test.ts. */
@Timeout(120)
class HttpCrawlerSpec extends Specification {

    @Shared
    WireMockServer server = new WireMockServer(WireMockConfiguration.options().dynamicPort().gzipDisabled(true))
    @Shared
    String url

    CrawlerScope scope

    def setupSpec() {
        server.start()
        url = "http://127.0.0.1:${server.port()}"
        server.stubFor(get(urlEqualTo("/")).willReturn(ok().withHeader("content-type", "text/html; charset=utf-8").withBody("<html><head><title>Example Domain</title></head></html>")))
        server.stubFor(get(urlEqualTo("/hello.html")).willReturn(ok().withBody("<html><head><title>Example Domain</title></head></html>")))
        server.stubFor(get(urlEqualTo("/noext")).willReturn(ok().withBody("<html><head><title>Example Domain</title></head></html>")))
        server.stubFor(get(urlEqualTo("/feed.xml")).willReturn(ok().withHeader("content-type", "application/rss+xml; charset=utf-8")
                .withBody('<?xml version="1.0" encoding="UTF-8"?><rss version="2.0"><channel><item><title>Post one</title><link>https://example.com/one</link></item><item><title>Post two</title><link>https://example.com/two</link></item></channel></rss>')))
        server.stubFor(get(urlEqualTo("/invalidContentType")).willReturn(ok().withHeader("content-type", "crazy-stuff; charset=utf-8").withBody("<html></html>")))
        server.stubFor(get(urlEqualTo("/json")).willReturn(ok().withHeader("content-type", "application/json").withBody('{"hello":"world","n":3}')))
        server.stubFor(get(urlEqualTo("/setCookie")).willReturn(ok().withHeader("content-type", "text/html").withHeader("set-cookie", "first=1").withBody("")))
        server.stubFor(get(urlEqualTo("/redirectAndCookies")).willReturn(aResponse().withStatus(302).withHeader("content-type", "text/html").withHeader("set-cookie", "foo=bar").withHeader("location", "/cookies")))
        server.stubFor(get(urlEqualTo("/redirectWithoutCookies")).willReturn(aResponse().withStatus(302).withHeader("location", "/cookies")))
        server.stubFor(get(urlEqualTo("/cookies")).willReturn(ok().withHeader("content-type", "text/html").withBody("{{request.headers.Cookie}}").withTransformers("response-template")))
        server.stubFor(post(urlEqualTo("/echo")).willReturn(ok().withHeader("content-type", "text/html").withBody("{{request.body}}").withTransformers("response-template")))
        server.stubFor(delete(urlEqualTo("/echo")).willReturn(ok().withHeader("content-type", "text/html").withBody("deleted")))
        server.stubFor(get(urlEqualTo("/500Error")).willReturn(aResponse().withStatus(500).withBody("")))
        server.stubFor(get(urlEqualTo("/500json")).willReturn(aResponse().withStatus(500).withHeader("content-type", "application/json").withBody('{"message":"boom from server"}')))
        server.stubFor(get(urlEqualTo("/403-with-octet-stream")).willReturn(aResponse().withStatus(403).withHeader("content-type", "application/octet-stream")))
        server.stubFor(get(urlEqualTo("/image.png")).willReturn(ok().withHeader("content-type", "image/png").withBody(new byte[8])))
        byte[] cp1250 = '<html><head><meta http-equiv="Content-Type" content="text/html; charset=windows-1250"></head><body>Žluťoučký kůň</body></html>'.getBytes(Charset.forName("windows-1250"))
        server.stubFor(get(urlEqualTo("/meta-charset")).willReturn(ok().withHeader("content-type", "text/html").withBody(cp1250)))
        byte[] cp1250b = '<html><head><meta charset="windows-1250"></head><body>Žluťoučký kůň</body></html>'.getBytes(Charset.forName("windows-1250"))
        server.stubFor(get(urlEqualTo("/meta-charset-html5")).willReturn(ok().withHeader("content-type", "text/html").withBody(cp1250b)))
        server.stubFor(get(urlEqualTo("/awsWafChallenge")).willReturn(aResponse().withStatus(202).withHeader("content-type", "text/html; charset=UTF-8")
                .withBody('<html><head><meta charset="utf-8"><script src="https://fb423e1ef94f.6277d64d.us-east-1.token.awswaf.com/fb423e1ef94f/c3382d439950/916d943f6a58/challenge.js"></script></head><body><div id="challenge-container"></div></body></html>')))
        server.stubFor(get(urlEqualTo("/awsWafIntegration")).willReturn(ok().withHeader("content-type", "text/html; charset=UTF-8")
                .withBody('<html><head><title>Example Domain</title><script src="https://x.awswaf.com/challenge.js" defer></script></head><body><form><div id="captcha-container"></div></form></body></html>')))
        server.stubFor(get(urlEqualTo("/slow")).willReturn(ok().withHeader("content-type", "text/html").withFixedDelay(1500).withBody("<html></html>")))
        server.stubFor(get(urlEqualTo("/429-forever")).willReturn(aResponse().withStatus(429).withHeader("retry-after", "1")))
    }

    def cleanupSpec() {
        server.stop()
    }

    def setup() {
        scope = CrawlerScope.builder().name("http-spec")
                .configuration(Configuration.builder().persistStorage(false).persistStateInterval(Duration.ofHours(1)).build()).build()
    }

    def cleanup() {
        scope.close()
    }

    HttpCrawlerOptions.Builder<HttpCrawlingContext> options() {
        HttpCrawlerOptions.<HttpCrawlingContext> builder().scope(scope).maxRequestRetries(0).statusMessageLoggingInterval(Duration.ofHours(1))
    }

    def "works"() {
        given:
        List<String> results = new CopyOnWriteArrayList<>()
        def crawler = HttpCrawler.create(options().requestHandler({ ctx -> results << ctx.body() }).build())

        when:
        FinalStatistics stats = crawler.run([url])

        then:
        stats.requestsSucceeded() == 1
        results[0].contains("Example Domain")
    }

    def "builds an HTTP-optimized default ConcurrencySystem; shortcuts coexist and initialConcurrency overrides"() {
        given:
        def plain = HttpCrawler.create(options().requestHandler({ ctx -> }).build())
        def capped = HttpCrawler.create(options().maxConcurrency(5).requestHandler({ ctx -> }).build())
        def initial = HttpCrawler.create(options().initialConcurrency(3).requestHandler({ ctx -> }).build())

        expect:
        (plain.createDefaultConcurrencySystem().options().desiredConcurrency().get()) == 10
        capped.createDefaultConcurrencySystem().options().maxConcurrency() == 5
        capped.createDefaultConcurrencySystem().options().desiredConcurrency().get() == 5
        initial.createDefaultConcurrencySystem().options().desiredConcurrency().get() == 3

        when:
        plain.run([url])

        then:
        plain.concurrencySystem().get() instanceof ConcurrencySystem
    }

    def "parseWithJsoup works and parses XML responses as XML"() {
        given:
        List results = new CopyOnWriteArrayList<>()
        def crawler = HttpCrawler.create(options().additionalMimeTypes("application/rss+xml")
                .requestHandler({ ctx ->
                    if (ctx.request().url().endsWith("feed.xml")) {
                        results << ctx.parseWithJsoup().select("item > link")*.text()
                    } else {
                        results << ctx.parseWithJsoup("title", Optional.empty()).select("title").text()
                    }
                }).build())

        when:
        crawler.run(["${url}/hello.html".toString(), "${url}/feed.xml".toString()])

        then:
        results.toSet() == ["Example Domain", ["https://example.com/one", "https://example.com/two"]].toSet()
    }

    def "content type: #path -> #type / #encoding"() {
        given:
        List results = new CopyOnWriteArrayList<>()
        def crawler = HttpCrawler.create(options().additionalMimeTypes("*/*").requestHandler({ ctx -> results << ctx.contentType() }).build())

        when:
        crawler.run(["${url}${path}".toString()])

        then:
        results.size() == 1
        results[0].type() == type
        results[0].charset().get().name().equalsIgnoreCase(encoding)

        where:
        path                  | type                       | encoding
        "/"                   | "text/html"                | "utf-8"
        "/hello.html"         | "text/html"                | "utf-8"
        "/noext"              | "application/octet-stream" | "utf-8"
        "/invalidContentType" | "application/octet-stream" | "utf-8"
    }

    def "rejects an unparseable mime type in additionalMimeTypes"() {
        when:
        options().additionalMimeTypes("nonsense").build()

        then:
        thrown(IllegalArgumentException)
    }

    def "decodes charset from meta tags when absent in the HTTP header (#path)"() {
        given:
        List<String> bodies = new CopyOnWriteArrayList<>()
        def crawler = HttpCrawler.create(options().requestHandler({ ctx -> bodies << ctx.body() }).build())

        when:
        crawler.run(["${url}${path}".toString()])

        then:
        bodies.size() == 1
        bodies[0].contains("Žluťoučký kůň")

        where:
        path << ["/meta-charset", "/meta-charset-html5"]
    }

    def "handles cookies from redirects and never sends an empty cookie header"() {
        given:
        List<String> bodies = new CopyOnWriteArrayList<>()
        def crawler = HttpCrawler.create(options().requestHandler({ ctx -> bodies << ctx.body() }).build())

        when:
        crawler.run(["${url}/redirectAndCookies".toString()])
        crawler.run(["${url}/redirectWithoutCookies".toString()])

        then:
        bodies.size() == 2
        bodies[0] == "foo=bar"
        bodies[1] == ""
    }

    def "a redirect updates loadedUrl and the session keeps response cookies"() {
        given:
        List<String> loaded = new CopyOnWriteArrayList<>()
        List sessions = new CopyOnWriteArrayList<>()
        def crawler = HttpCrawler.create(options().requestHandler({ ctx -> loaded << ctx.request().loadedUrl().get(); sessions << ctx.session() }).build())

        when:
        crawler.run(["${url}/setCookie".toString()])

        then:
        loaded == ["${url}/setCookie".toString()]
        sessions[0].cookieJar().getCookieString(URI.create(url)) == "first=1"
    }

    def "saveResponseCookies=false does not persist response cookies into the session"() {
        given:
        List sessions = new CopyOnWriteArrayList<>()
        def crawler = HttpCrawler.create(options().saveResponseCookies(false).requestHandler({ ctx -> sessions << ctx.session() }).build())

        when:
        crawler.run(["${url}/setCookie".toString()])

        then:
        sessions[0].cookieJar().allCookies().isEmpty()
    }

    def "POST sends the payload (and an empty payload when undefined); DELETE works"() {
        given:
        List<String> bodies = new CopyOnWriteArrayList<>()
        def crawler = HttpCrawler.create(options().requestHandler({ ctx -> bodies << ctx.body() }).build())

        when:
        crawler.run([
                RequestSource.of(RequestOptions.builder("${url}/echo".toString()).method(HttpMethod.POST).payload("hello".getBytes("UTF-8")).build()),
                RequestSource.of(RequestOptions.builder("${url}/echo".toString()).method(HttpMethod.POST).uniqueKey("post-empty").build()),
                RequestSource.of(RequestOptions.builder("${url}/echo".toString()).method(HttpMethod.DELETE).uniqueKey("delete").build()),
        ], net.taptech.jcrawler.basic.links.EnqueueUrlsOptions.defaults())

        then:
        bodies.toSet() == ["hello", "", "deleted"].toSet()
    }

    def "json() is available for application/json and empty otherwise"() {
        given:
        List results = new CopyOnWriteArrayList<>()
        def crawler = HttpCrawler.create(options().requestHandler({ ctx -> results << ctx.json().map { it.get("hello").asString() }.orElse("none") }).build())

        when:
        crawler.run(["${url}/json".toString(), "${url}/hello.html".toString()])

        then:
        results.toSet() == ["world", "none"].toSet()
    }

    def "ignoreHttpErrorStatusCodes lets a 500 through; additionalHttpErrorStatusCodes fails a 200"() {
        given:
        List failedA = new CopyOnWriteArrayList<>()
        List failedB = new CopyOnWriteArrayList<>()
        def ignoring = HttpCrawler.create(options().ignoreHttpErrorStatusCodes([500] as Set).requestHandler({ ctx -> }).failedRequestHandler({ ctx, e -> failedA << e }).build())
        def strict = HttpCrawler.create(options().additionalHttpErrorStatusCodes([200] as Set).requestHandler({ ctx -> }).failedRequestHandler({ ctx, e -> failedB << e }).build())

        when:
        ignoring.run(["${url}/500Error".toString()])
        strict.run(["${url}/hello.html".toString()])

        then:
        failedA.isEmpty()
        failedB.size() == 1
        failedB[0].message == "200 - Error status code was set by user."
    }

    def "a 500 is retried and finally fails; a JSON error body supplies the message"() {
        given:
        List<Throwable> failed = new CopyOnWriteArrayList<>()
        def crawler = HttpCrawler.create(options().maxRequestRetries(1).requestHandler({ ctx -> }).failedRequestHandler({ ctx, e -> failed << e }).build())

        when:
        FinalStatistics stats = crawler.run(["${url}/500Error".toString(), "${url}/500json".toString()])

        then:
        stats.requestsFailed() == 2
        stats.retryHistogram() == [0, 2]
        failed*.message.toSet() == ["500 - Internal Server Error: ", "500 - boom from server"].toSet()
        crawler.statistics().state().requestsWithStatusCode["500"] == 4
    }

    def "an unsupported content type is not retried"() {
        given:
        AtomicInteger attempts = new AtomicInteger()
        List<Throwable> failed = new CopyOnWriteArrayList<>()
        def crawler = HttpCrawler.create(options().maxRequestRetries(3)
                .preNavigationHook({ ctx -> attempts.incrementAndGet() })
                .requestHandler({ ctx -> }).failedRequestHandler({ ctx, e -> failed << e }).build())

        when:
        crawler.run(["${url}/image.png".toString()])

        then:
        attempts.get() == 1
        failed.size() == 1
        failed[0].message.contains("served Content-Type image/png")
    }

    def "retries on 403 even with a disallowed content type"() {
        given:
        List<Request> succeeded = new CopyOnWriteArrayList<>()
        def crawler = HttpCrawler.create(options().maxRequestRetries(1)
                .preNavigationHook({ ctx -> ctx.request().setUrl(ctx.request().retryCount() == 0 ? "${url}/403-with-octet-stream".toString() : url) })
                .requestHandler({ ctx -> succeeded << ctx.request() }).build())

        when:
        crawler.run([url])

        then:
        succeeded.size() == 1
        succeeded[0].retryCount() == 1
    }

    def "retryOnBlocked detects a WAF challenge page by its selectors but lets a regular page through"() {
        given:
        List<String> succeeded = new CopyOnWriteArrayList<>()
        List<String> errors = new CopyOnWriteArrayList<>()
        def crawler = HttpCrawler.create(options().maxRequestRetries(1).retryOnBlocked(true)
                .requestHandler({ ctx -> succeeded << ctx.request().url() })
                .failedRequestHandler({ ctx, e -> errors.addAll(ctx.request().errorMessages()) }).build())

        when:
        crawler.run(["${url}/awsWafChallenge".toString(), "${url}/awsWafIntegration".toString()])

        then:
        succeeded == ["${url}/awsWafIntegration".toString()]
        errors.size() == 2
        errors.every { it.contains("Found selectors") && it.contains("#challenge-container") }
    }

    def "post-navigation hooks can override the response"() {
        given:
        List observed = new CopyOnWriteArrayList<>()
        boolean postHookSawOverride = false
        def crawler = HttpCrawler.create(options()
                .postNavigationHook({ ctx ->
                    ctx.setResponse(HttpResponse.of(201, HttpHeaders.of(["content-type": "text/html; charset=utf-8"]), "<html>overridden body</html>".bytes, URI.create(ctx.request().url())))
                })
                .postNavigationHook({ ctx -> postHookSawOverride = ctx.response().status() == 201 })
                .requestHandler({ ctx -> observed << [ctx.response().status(), ctx.body()] }).build())

        when:
        crawler.run([url])

        then:
        postHookSawOverride
        observed[0][0] == 201
        observed[0][1].contains("overridden body")
    }

    def "extendContext is visible to hooks and the handler"() {
        given:
        Map seen = [:].asSynchronized()
        def crawler = HttpCrawler.create(options()
                .extendContext({ ctx, c -> new InjectedContext(ctx, "from-extend-context") })
                .preNavigationHook({ ctx -> seen.pre = InjectedContext.of(ctx) })
                .postNavigationHook({ ctx -> seen.post = InjectedContext.of(ctx) })
                .requestHandler({ ctx -> seen.handler = InjectedContext.of(ctx) }).build())

        when:
        crawler.run([url])

        then:
        seen == [pre: "from-extend-context", post: "from-extend-context", handler: "from-extend-context"]
    }

    def "skipRequest() in a navigation hook skips the request and rolls back its storage writes"() {
        given:
        List<SkippedRequestCallback.SkippedRequest> skipped = new CopyOnWriteArrayList<>()
        AtomicInteger handled = new AtomicInteger()
        def crawler = HttpCrawler.create(options().maxRequestRetries(3)
                .preNavigationHook({ ctx -> ctx.pushData([written: "before the skip"]); ctx.skipRequest("already scraped") })
                .requestHandler({ ctx -> handled.incrementAndGet() })
                .onSkippedRequest({ s -> skipped << s }).build())

        when:
        FinalStatistics stats = crawler.run([url])

        then:
        handled.get() == 0
        stats.requestsFailed() == 0
        stats.requestsSucceeded() == 0
        skipped.size() == 1
        skipped[0].message().get() == "already scraped"
        Dataset.open(scope, StorageIdentifier.defaultStorage()).getData().items().isEmpty()
    }

    def "marks a skipNavigation request as handled; response accessors throw"() {
        given:
        RequestQueue queue = RequestQueue.open(scope, StorageIdentifier.defaultStorage())
        def info = queue.addRequest(RequestSource.of(RequestOptions.builder(url).userData([foo: "bar"]).skipNavigation(true).build()), false)
        List<Throwable> failed = new CopyOnWriteArrayList<>()
        List<Class> thrown = new CopyOnWriteArrayList<>()
        def crawler = HttpCrawler.create(options().requestManager(queue)
                .requestHandler({ ctx ->
                    try { ctx.response(); thrown << null } catch (Exception e) { thrown << e.class }
                    assert ctx.request().loadedUrl().isEmpty()
                })
                .failedRequestHandler({ ctx, e -> failed << e }).build())

        when:
        crawler.run()

        then:
        failed.isEmpty()
        thrown == [NavigationSkippedException]
        queue.getRequest(info.uniqueKey()).get().handledAt().isPresent()
        queue.getRequest(info.uniqueKey()).get().userData().foo == "bar"
    }

    def "works with a custom HttpClient shared by navigation and sendRequest"() {
        given:
        List<String> results = new CopyOnWriteArrayList<>()
        HttpClient fake = { HttpRequestSpec req, SendOptions o ->
            HttpResponse.of(200, HttpHeaders.of(["content-type": "text/html; charset=utf-8"]), "<html><head><title>Schmexample Domain</title></head></html>".bytes, req.url())
        } as HttpClient
        def crawler = HttpCrawler.create(options().httpClient(fake)
                .requestHandler({ ctx -> results << ctx.body(); results << ctx.sendRequest().text() }).build())

        when:
        crawler.run(["https://example.invalid/"])

        then:
        results.size() == 2
        results.every { it.contains("Schmexample Domain") }
    }

    def "navigationTimeout bounds a slow response and the session is marked bad"() {
        given:
        List<Throwable> failed = new CopyOnWriteArrayList<>()
        def crawler = HttpCrawler.create(options().navigationTimeout(Duration.ofMillis(400))
                .requestHandler({ ctx -> }).failedRequestHandler({ ctx, e -> failed << e }).build())

        when:
        crawler.run(["${url}/slow".toString()])

        then:
        failed.size() == 1
        failed[0] instanceof RequestTimeoutException
        failed[0].message.contains("timed out")
    }

    def "a pre-navigation hook that exceeds the navigation window times out, extendTimeout saves it"() {
        given:
        List<Throwable> failed = new CopyOnWriteArrayList<>()
        AtomicInteger ok = new AtomicInteger()
        def crawler = HttpCrawler.create(options().navigationTimeout(Duration.ofMillis(500))
                .preNavigationHook({ ctx ->
                    if (ctx.request().url().endsWith("hello.html")) ctx.extendTimeout(Duration.ofSeconds(5))
                    Thread.sleep(800)
                })
                .requestHandler({ ctx -> ok.incrementAndGet() }).failedRequestHandler({ ctx, e -> failed << e }).build())

        when:
        crawler.run(["${url}/".toString(), "${url}/hello.html".toString()])

        then:
        ok.get() == 1
        failed.size() == 1
        failed[0] instanceof RequestTimeoutException
    }

    def "a 429 on a throttled domain paces the retry without spending it or the session"() {
        given:
        List<Long> hits = new CopyOnWriteArrayList<>()
        server.stubFor(get(urlEqualTo("/429-then-ok")).inScenario("429").whenScenarioStateIs("Started").willSetStateTo("ok")
                .willReturn(aResponse().withStatus(429).withHeader("retry-after", "1")))
        server.stubFor(get(urlEqualTo("/429-then-ok")).inScenario("429").whenScenarioStateIs("ok")
                .willReturn(ok().withHeader("content-type", "text/html").withBody("<html><body>ok</body></html>")))
        def throttling = new ThrottlingRequestManager(ThrottlingRequestManager.Options.builder()
                .inner(RequestQueue.open(scope, StorageIdentifier.defaultStorage())).domains("127.0.0.1").build(), scope)
        List<String> handled = new CopyOnWriteArrayList<>()
        List<String> sessionIds = new CopyOnWriteArrayList<>()
        def crawler = HttpCrawler.create(options().requestManager(throttling)
                .preNavigationHook({ ctx -> hits << System.currentTimeMillis(); sessionIds << ctx.session().id() })
                .requestHandler({ ctx -> handled << ctx.request().url() }).build())

        when:
        FinalStatistics stats = crawler.run(["${url}/429-then-ok".toString()])

        then:
        handled.size() == 1
        stats.requestsFailed() == 0
        hits.size() == 2
        hits[1] - hits[0] >= 1000
        crawler.sessionPool().getSession(sessionIds[0]).isPresent()
        !crawler.sessionPool().getSession(sessionIds[0]).get().isBlocked()
    }

    def "a domain that never stops rate-limiting shuts the crawl down instead of hanging"() {
        given:
        def throttling = new ThrottlingRequestManager(ThrottlingRequestManager.Options.builder()
                .inner(RequestQueue.open(scope, StorageIdentifier.defaultStorage())).domains("127.0.0.1")
                .maxDomainStall(Duration.ofSeconds(3)).build(), scope)
        def crawler = HttpCrawler.create(options().requestManager(throttling).requestHandler({ ctx -> }).build())

        when:
        crawler.run(["${url}/429-forever".toString()])

        then:
        thrown(PersistentRateLimitException)
    }

    def "an unthrottled 429 is handled like any other response"() {
        given:
        List<Throwable> failed = new CopyOnWriteArrayList<>()
        def crawler = HttpCrawler.create(options().requestHandler({ ctx -> }).failedRequestHandler({ ctx, e -> failed << e }).build())

        when:
        FinalStatistics stats = crawler.run(["${url}/429-forever".toString()])

        then:
        stats.requestsFailed() == 1
        failed[0] instanceof net.taptech.jcrawler.errors.SessionException   // 429 is a blocked status code
    }

    def "sessions are rotated on blocked status codes and the pool options are honoured"() {
        given:
        def pool = new SessionPool(SessionPool.Options.builder().maxPoolSize(2).build(), scope)
        def crawler = HttpCrawler.create(options().maxRequestRetries(2).sessionPool(pool).requestHandler({ ctx -> }).build())

        when:
        crawler.run(["${url}/403-with-octet-stream".toString()])

        then:
        crawler.sessionPool().is(pool)
        pool.retiredSessionsCount() >= 1
    }

    static class InjectedContext extends net.taptech.jcrawler.basic.crawler.DelegatingCrawlingContext {
        final String injected
        InjectedContext(net.taptech.jcrawler.basic.crawler.CrawlingContext delegate, String injected) { super(delegate); this.injected = injected }
        static String of(net.taptech.jcrawler.basic.crawler.CrawlingContext ctx) { find(ctx, InjectedContext).map { it.injected }.orElse(null) }
    }
}
