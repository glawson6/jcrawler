package net.taptech.jcrawler.jsoup

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.core.WireMockConfiguration
import net.taptech.jcrawler.basic.crawler.CrawlingContext
import net.taptech.jcrawler.basic.errors.MissingRouteException
import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions
import net.taptech.jcrawler.basic.session.SessionPool
import net.taptech.jcrawler.basic.statistics.FinalStatistics
import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.core.CrawlerScope
import net.taptech.jcrawler.errors.RequestTimeoutException
import net.taptech.jcrawler.request.RequestList
import net.taptech.jcrawler.request.RequestOptions
import net.taptech.jcrawler.request.RequestSource
import net.taptech.jcrawler.storage.Dataset
import net.taptech.jcrawler.storage.StorageIdentifier
import net.taptech.jcrawler.utils.url.EnqueueStrategy
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

import static com.github.tomakehurst.wiremock.client.WireMock.*

/** Ported from test/core/crawlers/cheerio-crawler.test.ts; serves a 50-page site from WireMock. */
@Timeout(180)
class JsoupCrawlerSpec extends Specification {

    static final int PAGES = 50

    @Shared
    WireMockServer server = new WireMockServer(WireMockConfiguration.options().dynamicPort().gzipDisabled(true))
    @Shared
    String url

    CrawlerScope scope

    def setupSpec() {
        server.start()
        url = "http://127.0.0.1:${server.port()}"
        server.stubFor(get(urlEqualTo("/robots.txt")).willReturn(ok().withHeader("content-type", "text/plain").withBody("User-agent: *\nDisallow: /private/\n")))
        for (int i = 1; i <= PAGES; i++) {
            String links = (1..PAGES).collect { "<a href=\"/page/${it}\">p${it}</a>" }.join("") +
                    '<a href="/private/secret">secret</a><a href="https://other.example/x">ext</a><a href="/static/style.css">css</a>'
            server.stubFor(get(urlEqualTo("/page/${i}")).willReturn(ok().withHeader("content-type", "text/html; charset=utf-8")
                    .withBody("<html><head><title>Title ${i}</title></head><body><h1>Page ${i}</h1>${links}</body></html>")))
        }
        server.stubFor(get(urlEqualTo("/private/secret")).willReturn(ok().withHeader("content-type", "text/html").withBody("<html><title>Secret</title></html>")))
        server.stubFor(get(urlEqualTo("/static/style.css")).willReturn(ok().withHeader("content-type", "text/css").withBody("body{}")))
        server.stubFor(get(urlEqualTo("/special/redirect")).willReturn(aResponse().withStatus(302).withHeader("location", "http://localhost:${server.port()}/special/redirected")))
        server.stubFor(get(urlEqualTo("/special/redirected")).willReturn(ok().withHeader("content-type", "text/html")
                .withBody("<html><head><title>Redirecting outside</title></head><body><a href=\"/page/1\">same origin as the redirect target</a></body></html>")))
        server.stubFor(get(urlEqualTo("/special/headers")).willReturn(ok().withHeader("content-type", "application/json")
                .withBody('{"headers":{"cookie":"{{request.headers.Cookie}}"}}').withTransformers("response-template")))
        server.stubFor(get(urlEqualTo("/special/entities")).willReturn(ok().withHeader("content-type", "text/html").withBody("<html><body><p>&quot;Hello&quot; &amp; &lt;bye&gt; &#8364;</p></body></html>")))
        server.stubFor(get(urlEqualTo("/special/not%20encoded")).willReturn(ok().withHeader("content-type", "text/html").withBody("<html><head><title>Not encoded</title></head></html>")))
        server.stubFor(get(urlEqualTo("/special/slow")).willReturn(ok().withHeader("content-type", "text/html").withFixedDelay(1500).withBody("<html></html>")))
        server.stubFor(get(urlEqualTo("/special/xml")).willReturn(ok().withHeader("content-type", "application/xml").withBody('<?xml version="1.0"?><root><item>one</item><link>https://a.example/</link></root>')))
    }

    def cleanupSpec() {
        server.stop()
    }

    def setup() {
        scope = CrawlerScope.builder().name("jsoup-spec")
                .configuration(Configuration.builder().persistStorage(false).persistStateInterval(Duration.ofHours(1)).build()).build()
    }

    def cleanup() {
        scope.close()
    }

    def options() {
        JsoupCrawler.optionsBuilder().scope(scope).maxRequestRetries(0).statusMessageLoggingInterval(Duration.ofHours(1))
    }

    def "crawls a 50-page site through enqueueLinks with an include glob"() {
        given:
        def crawler = new JsoupCrawler(options().maxConcurrency(10)
                .requestHandler({ ctx ->
                    ctx.pushData([url: ctx.request().url(), title: ctx.title(), h1: ctx.selectFirst("h1").text()])
                    ctx.enqueueLinks(EnqueueUrlsOptions.builder().includeGlobs("${url}/page/*".toString()).build())
                }).build())

        when:
        FinalStatistics stats = crawler.run(["${url}/page/1".toString()])

        then:
        stats.requestsSucceeded() == PAGES
        stats.requestsFailed() == 0
        def items = Dataset.open(scope, StorageIdentifier.defaultStorage()).getData().items()
        items.size() == PAGES
        items*.title.toSet() == (1..PAGES).collect { "Title ${it}".toString() }.toSet()
    }

    def "enqueueLinks defaults to SAME_HOSTNAME and honours robots.txt when enabled"() {
        given:
        List<String> handled = new CopyOnWriteArrayList<>()
        def crawler = new JsoupCrawler(options().respectRobotsTxtFile(true).maxRequestsPerCrawl(60L)
                .requestHandler({ ctx -> handled << ctx.request().url(); ctx.enqueueLinks() }).build())

        when:
        crawler.run(["${url}/page/1".toString()])

        then:
        !handled.any { it.contains("/private/") }
        !handled.any { it.contains("other.example") }
        handled.any { it.endsWith("/static/style.css") } == false   // css fails the MIME check but was enqueued
        crawler.statistics().state().requestsFailed == 1            // the css request
    }

    def "works with a RequestList and an explicit router"() {
        given:
        def requestList = RequestList.open(scope, "list", (1..4).collect { RequestSource.of("${url}/page/${it}".toString()) })
        List<String> processed = new CopyOnWriteArrayList<>()
        List failed = new CopyOnWriteArrayList<>()
        def crawler = new JsoupCrawler(options().requestList(requestList).minConcurrency(2).maxConcurrency(2)
                .failedRequestHandler({ ctx, e -> failed << e }).build())
        crawler.router().addDefaultHandler({ ctx -> processed << ctx.document().title() + "|" + ctx.body().length() })

        when:
        crawler.run()

        then:
        processed.size() == 4
        failed.isEmpty()
        processed.every { it.startsWith("Title ") && !it.endsWith("|0") }
    }

    def "throws when no requestHandler nor default route is provided"() {
        given:
        def crawler = new JsoupCrawler(options().build())

        when:
        crawler.run(["${url}/page/1".toString()])

        then:
        MissingRouteException e = thrown()
        e.message.startsWith("Route not found for label 'undefined'.")
    }

    def "works with skipNavigation"() {
        given:
        List seen = new CopyOnWriteArrayList<>()
        def crawler = new JsoupCrawler(options().requestHandler({ ctx ->
            try { ctx.document(); seen << "doc" } catch (net.taptech.jcrawler.basic.errors.NavigationSkippedException e) { seen << "skipped" }
        }).build())

        when:
        def stats = crawler.run([RequestSource.of(RequestOptions.builder("${url}/page/1".toString()).skipNavigation(true).build())], EnqueueUrlsOptions.defaults())

        then:
        stats.requestsSucceeded() == 1
        seen == ["skipped"]
    }

    def "works with not encoded urls"() {
        given:
        List<String> titles = new CopyOnWriteArrayList<>()
        def crawler = new JsoupCrawler(options().requestHandler({ ctx -> titles << ctx.title() }).build())

        when:
        crawler.run(["${url}/special/not encoded".toString()])

        then:
        titles == ["Not encoded"]
    }

    def "times out after navigationTimeout and after requestHandlerTimeout"() {
        given:
        List<Throwable> failed = new CopyOnWriteArrayList<>()
        def crawler = new JsoupCrawler(options().navigationTimeout(Duration.ofMillis(500)).requestHandlerTimeout(Duration.ofMillis(500))
                .requestHandler({ ctx -> if (ctx.request().url().endsWith("/page/2")) Thread.sleep(1200) })
                .failedRequestHandler({ ctx, e -> failed << e }).build())

        when:
        crawler.run(["${url}/special/slow".toString(), "${url}/page/2".toString()])

        then:
        failed.size() == 2
        failed.every { it instanceof RequestTimeoutException }
    }

    def "merges request and session cookies into one header"() {
        given:
        List responses = new CopyOnWriteArrayList<>()
        def pool = new SessionPool(SessionPool.Options.builder().maxPoolSize(1).build(), scope)
        def crawler = new JsoupCrawler(options().saveResponseCookies(false).sessionPool(pool)
                .preNavigationHook({ ctx ->
                    ctx.session().cookieJar().setCookie("foo=bar1", URI.create(ctx.request().url()))
                    ctx.session().cookieJar().setCookie("other=cookie1", URI.create(ctx.request().url()))
                    ctx.request().headers().cookie = ctx.request().headers().cookie + "; coo=kie"
                })
                .requestHandler({ ctx -> responses << ctx.json().get().get("headers").get("cookie").asString() }).build())

        when:
        crawler.run([RequestSource.of(RequestOptions.builder("${url}/special/headers".toString()).headers([cookie: "foo=bar2; baz=123"]).build())], EnqueueUrlsOptions.defaults())

        then:
        responses.size() == 1
        responses[0].split("; ").toList().toSet() == ["foo=bar2", "other=cookie1", "baz=123", "coo=kie"].toSet()
    }

    def "jsoup decodes html entities and parses xml as xml"() {
        given:
        List results = new CopyOnWriteArrayList<>()
        def crawler = new JsoupCrawler(options().requestHandler({ ctx ->
            results << (ctx.request().url().endsWith("xml") ? ctx.select("root > link").text() : ctx.selectFirst("p").text())
        }).build())

        when:
        crawler.run(["${url}/special/entities".toString(), "${url}/special/xml".toString()])

        then:
        results.toSet() == ['"Hello" & <bye> €', "https://a.example/"].toSet()
    }

    def "enqueueLinks skips links that don't match the strategy after a redirect"() {
        given:
        List<String> succeeded = new CopyOnWriteArrayList<>()
        def crawler = new JsoupCrawler(options().maxConcurrency(1)
                .requestHandler({ ctx -> succeeded << ctx.title(); ctx.enqueueLinks(EnqueueUrlsOptions.builder().strategy(EnqueueStrategy.SAME_ORIGIN).build()) }).build())

        when:
        crawler.run(["${url}/special/redirect".toString()])

        then:
        succeeded == ["Redirecting outside"]
    }

    def "enqueueLinks respects maxCrawlDepth"() {
        given:
        List<String> succeeded = new CopyOnWriteArrayList<>()
        def crawler = new JsoupCrawler(options().maxCrawlDepth(1).maxRequestsPerCrawl(100L).maxConcurrency(1)
                .requestHandler({ ctx -> succeeded << ctx.title(); ctx.enqueueLinks(EnqueueUrlsOptions.builder().includeGlobs("${url}/page/*".toString()).build()) }).build())

        when:
        crawler.run(["${url}/page/1".toString()])

        then:
        succeeded.size() == PAGES     // depth 0 = page 1, depth 1 = all 50 pages (49 new); nothing deeper
    }

    def "extractLinks and the crawling context type"() {
        given:
        List seen = new CopyOnWriteArrayList<>()
        def crawler = new JsoupCrawler(options().requestHandler({ JsoupCrawlingContext ctx ->
            seen << ctx.extractLinks().size()
            seen << (ctx instanceof CrawlingContext)
            seen << ctx.querySelectorOne("h1").text()
        }).build())

        when:
        crawler.run(["${url}/page/7".toString()])

        then:
        seen == [PAGES + 3, true, "Page 7"]
    }
}
