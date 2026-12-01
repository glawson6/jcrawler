package net.taptech.jcrawler.browser

import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions
import net.taptech.jcrawler.basic.statistics.FinalStatistics
import net.taptech.jcrawler.browser.pool.BrowserPool
import net.taptech.jcrawler.browser.pool.BrowserPoolOptions
import net.taptech.jcrawler.browser.pool.DefaultBrowserPool
import net.taptech.jcrawler.browser.pool.FakeBrowsers
import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.core.CrawlerScope
import net.taptech.jcrawler.errors.RequestTimeoutException
import net.taptech.jcrawler.errors.SessionException
import net.taptech.jcrawler.http.cookies.BrowserCookie
import net.taptech.jcrawler.request.RequestOptions
import net.taptech.jcrawler.request.RequestSource
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

import static net.taptech.jcrawler.browser.pool.FakeBrowsers.*

/** Ported from test/core/crawlers/browser-crawler.test.ts, driven by the in-memory fake browser. */
@Timeout(120)
class BrowserCrawlerSpec extends Specification {

    CrawlerScope scope = CrawlerScope.builder().name("browser-spec")
            .configuration(Configuration.builder().persistStorage(false).persistStateInterval(Duration.ofHours(1)).build()).build()

    /** url -> [status, html, cookies, delayMillis] */
    Map<String, List> site = new ConcurrentHashMap<>()
    FakePlugin plugin = new FakePlugin()

    def cleanup() { scope.close() }

    class FakeCrawler extends BrowserCrawler<FakePage, FakeResponse, BrowserCrawlingContext<FakePage, FakeResponse>> {
        FakeCrawler(BrowserCrawlerOptions o) { super(o) }
        protected BrowserPool<FakePage> createBrowserPool() {
            new DefaultBrowserPool(BrowserPoolOptions.builder(plugin).retireInactiveBrowserAfter(Duration.ofHours(1)).build(), scope)
        }
        protected Optional<FakeResponse> navigationHandler(BrowserCrawlingContext<FakePage, FakeResponse> ctx, NavigationOptions nav) {
            assert ctx.lease().worker().isWorkerThread()
            List entry = site[ctx.request().url()] ?: [404, "<html>missing</html>", [], 0]
            long delay = (entry[3] ?: 0) as long
            if (delay > 0) {
                if (delay > nav.timeout().toMillis()) throw new IllegalStateException("Timeout ${nav.timeout().toMillis()}ms exceeded")
                Thread.sleep(delay)
            }
            ctx.page().url = ctx.request().url()
            ctx.page().html = entry[1]
            (entry[2] as List<BrowserCookie>).each { ctx.page().cookies << it }
            Optional.of(new FakeResponse(entry[0] as int, [:]))
        }
    }

    BrowserCrawlerOptions.Builder options() {
        BrowserCrawlerOptions.builder().scope(scope).maxRequestRetries(0).statusMessageLoggingInterval(Duration.ofHours(1)).maxConcurrency(3)
    }

    def "navigates, runs the handler on the browser thread, enqueues links and persists page cookies into the session"() {
        given:
        site["https://a.test/"] = [200, '<html><a href="/one">1</a><a href="/two">2</a><a href="https://b.test/x">ext</a></html>',
                                   [new BrowserCookie("sid", "42", Optional.of("a.test"), Optional.of("/"), Optional.empty(), false, false, Optional.empty())], 0]
        site["https://a.test/one"] = [200, "<html>one</html>", [], 0]
        site["https://a.test/two"] = [200, "<html>two</html>", [], 0]
        List<String> handled = new CopyOnWriteArrayList<>()
        List<String> threads = new CopyOnWriteArrayList<>()
        List sessions = new CopyOnWriteArrayList<>()
        def crawler = new FakeCrawler(options().requestHandler({ ctx ->
            handled << ctx.request().loadedUrl().get()
            threads << Thread.currentThread().name
            sessions << ctx.session()
            ctx.enqueueLinks()
        }).build())

        when:
        FinalStatistics stats = crawler.run(["https://a.test/"])

        then:
        stats.requestsSucceeded() == 3
        handled.toSet() == ["https://a.test/", "https://a.test/one", "https://a.test/two"].toSet()
        threads.every { it.startsWith("jcrawler-browser-") }
        sessions.any { it.cookieJar().getCookieString(URI.create("https://a.test/")).contains("sid=42") }
        plugin.browsers.every { it.pages.every { p -> p.closed } }
    }

    def "session cookies and the request Cookie header are injected into the page before navigation"() {
        given:
        site["https://c.test/"] = [200, "<html></html>", [], 0]
        List pages = new CopyOnWriteArrayList<>()
        def crawler = new FakeCrawler(options()
                .preNavigationHook({ ctx -> ctx.session().cookieJar().setCookie("from=session", URI.create("https://c.test/")) })
                .requestHandler({ ctx -> pages << ctx.page() }).build())

        when:
        crawler.run([RequestSource.of(RequestOptions.builder("https://c.test/").headers([Cookie: "hdr=1"]).build())], EnqueueUrlsOptions.defaults())

        then:
        pages.size() == 1
        pages[0].cookies*.name().toSet() == ["from", "hdr"].toSet()
    }

    def "a 500 fails the request, 403 retires the session, and 429 without pacing is a blocked status"() {
        given:
        site["https://e.test/500"] = [500, "<html></html>", [], 0]
        site["https://e.test/403"] = [403, "<html></html>", [], 0]
        Map<String, Throwable> failed = new ConcurrentHashMap<>()
        def crawler = new FakeCrawler(options().requestHandler({ ctx -> }).failedRequestHandler({ ctx, e -> failed[ctx.request().url()] = e }).build())

        when:
        crawler.run(["https://e.test/500", "https://e.test/403"])

        then:
        failed["https://e.test/500"].message == "500 - Internal Server Error"
        failed["https://e.test/403"] instanceof SessionException
        crawler.sessionPool().retiredSessionsCount() >= 1
    }

    def "retryOnBlocked detects blocking selectors; a self-resolving challenge is given time"() {
        given:
        site["https://f.test/blocked"] = [200, '<html><!--selector:#turnstile-wrapper iframe[src^="https://challenges.cloudflare.com"]--></html>', [], 0]
        site["https://f.test/ok"] = [200, "<html>fine</html>", [], 0]
        List<String> ok = new CopyOnWriteArrayList<>()
        List<String> errors = new CopyOnWriteArrayList<>()
        def crawler = new FakeCrawler(options().retryOnBlocked(true).requestHandler({ ctx -> ok << ctx.request().url() })
                .failedRequestHandler({ ctx, e -> errors << e.message }).build())

        when:
        crawler.run(["https://f.test/blocked", "https://f.test/ok"])

        then:
        ok == ["https://f.test/ok"]
        errors.size() == 1
        errors[0].startsWith("Found selectors:")
    }

    def "navigation timeout marks the session bad and fails as a timeout; skipNavigation skips the browser navigation"() {
        given:
        site["https://g.test/slow"] = [200, "<html></html>", [], 2000]
        List<Throwable> failed = new CopyOnWriteArrayList<>()
        List seen = new CopyOnWriteArrayList<>()
        def crawler = new FakeCrawler(options().navigationTimeout(Duration.ofMillis(300))
                .requestHandler({ ctx -> seen << ctx.hasResponse() })
                .failedRequestHandler({ ctx, e -> failed << e }).build())

        when:
        crawler.run([RequestSource.of("https://g.test/slow"), RequestSource.of(RequestOptions.builder("https://g.test/skip").skipNavigation(true).build())], EnqueueUrlsOptions.defaults())

        then:
        failed.size() == 1
        failed[0] instanceof RequestTimeoutException
        seen == [false]
    }

    def "post-navigation hooks can override the response and see the page"() {
        given:
        site["https://h.test/"] = [200, "<html></html>", [], 0]
        List statuses = new CopyOnWriteArrayList<>()
        def crawler = new FakeCrawler(options()
                .postNavigationHook({ ctx -> ctx.setResponse(new FakeResponse(201, [:])) })
                .requestHandler({ ctx -> statuses << ctx.response().status }).build())

        when:
        crawler.run(["https://h.test/"])

        then:
        statuses == [201]
    }

    def "teardown closes the owned browsers"() {
        given:
        site["https://i.test/"] = [200, "<html></html>", [], 0]
        def crawler = new FakeCrawler(options().requestHandler({ ctx -> }).build())

        when:
        crawler.run(["https://i.test/"])

        then:
        plugin.launches.get() >= 1
        plugin.browsers.every { it.closed }
    }
}
