package net.taptech.jcrawler.playwright

import net.taptech.jcrawler.basic.errors.DownloadStartedException
import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions
import net.taptech.jcrawler.basic.statistics.FinalStatistics
import net.taptech.jcrawler.browser.pool.BrowserController
import net.taptech.jcrawler.browser.pool.BrowserPoolListener
import net.taptech.jcrawler.browser.pool.DefaultBrowserPool
import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.core.CrawlerScope
import net.taptech.jcrawler.errors.SessionException
import net.taptech.jcrawler.request.RequestOptions
import net.taptech.jcrawler.request.RequestSource
import spock.lang.Requires
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** Ported from test/core/crawlers/playwright-crawler.test.ts; browser-backed, run with -Pbrowser-tests. */
@Requires({ System.getProperty('jcrawler.browserTests') == 'true' })
@Timeout(300)
class PlaywrightCrawlerSpec extends Specification {

    @Shared
    StaticSite site = new StaticSite()

    CrawlerScope scope

    def setupSpec() {
    }

    def cleanupSpec() {
        site.close()
    }

    def setup() {
        scope = CrawlerScope.builder().name("pw-spec")
                .configuration(Configuration.builder().persistStorage(false).persistStateInterval(Duration.ofHours(1)).build()).build()
    }

    def cleanup() {
        scope.close()
    }

    PlaywrightCrawlerOptions.Builder options() {
        PlaywrightCrawler.optionsBuilder().scope(scope).headless(true).maxRequestRetries(0).statusMessageLoggingInterval(Duration.ofHours(1))
    }

    def "crawls server-rendered and JS-inserted links on the browser thread; page cookies reach the session"() {
        given:
        List<String> titles = new CopyOnWriteArrayList<>()
        List<String> threads = new CopyOnWriteArrayList<>()
        List sessions = new CopyOnWriteArrayList<>()
        List<BrowserController> launched = new CopyOnWriteArrayList<>()
        PlaywrightCrawler crawler = new PlaywrightCrawler(options().maxConcurrency(1)
                .requestHandler({ ctx ->
                    titles << ctx.onBrowserThread { ctx.page().title() }
                    threads << Thread.currentThread().name
                    sessions << ctx.session()
                    ctx.enqueueLinks()
                }).build())
        crawler.browserPool().addListener([onBrowserLaunched: { c -> launched << c }] as BrowserPoolListener)

        when:
        FinalStatistics stats = crawler.run([site.url + "/", site.url + "/cookie"])

        then:
        stats.requestsFailed() == 0
        titles.toSet() == ["Home", "Page A", "Page B", "JS only", "Cookie"].toSet()
        threads.every { it.startsWith("jcrawler-browser-") }
        sessions.any { it.cookieJar().getCookieString(URI.create(site.url + "/")).contains("tracked=1") }
        launched.size() >= 1
        launched.every { !it.browser().isConnected() }
        ((DefaultBrowserPool) crawler.browserPool()).openBrowserCount() == 0
    }

    def "the fingerprint is applied: navigator.webdriver is false and the UA matches"() {
        given:
        Map seen = new ConcurrentHashMap<>()
        PlaywrightCrawler crawler = new PlaywrightCrawler(options().requestHandler({ ctx ->
            seen.wd = ctx.onBrowserThread { ctx.page().innerText("#wd") }
            seen.ua = ctx.onBrowserThread { ctx.page().innerText("#ua") }
            seen.fp = ctx.lease().controller().launchContext().fingerprint().get().userAgent()
        }).build())

        when:
        crawler.run([site.url + "/webdriver"])

        then:
        seen.wd == "false"
        seen.ua == seen.fp
    }

    def "status codes: 500 fails, 403 is a session error, a download aborts navigation, and session cookies are sent"() {
        given:
        Map<String, Throwable> failed = new ConcurrentHashMap<>()
        List<String> echoed = new CopyOnWriteArrayList<>()
        PlaywrightCrawler crawler = new PlaywrightCrawler(options()
                .preNavigationHook({ ctx -> if (ctx.request().url().endsWith("/echo-cookie")) ctx.session().cookieJar().setCookie("sess=1", URI.create(site.url + "/")) })
                .requestHandler({ ctx -> if (ctx.request().url().endsWith("/echo-cookie")) echoed << ctx.onBrowserThread { ctx.page().innerText("#c") } })
                .failedRequestHandler({ ctx, e -> failed[ctx.request().url()] = e }).build())

        when:
        crawler.run([site.url + "/500", site.url + "/403", site.url + "/download", site.url + "/echo-cookie"])

        then:
        failed[site.url + "/500"].message == "500 - Internal Server Error"
        failed[site.url + "/403"] instanceof SessionException
        failed[site.url + "/download"] instanceof DownloadStartedException
        echoed.size() == 1
        echoed[0].contains("sess=1")
    }

    def "two concurrent requests run in two browsers; skipNavigation and navigation timeouts behave"() {
        given:
        List<BrowserController> launched = new CopyOnWriteArrayList<>()
        List<Throwable> failed = new CopyOnWriteArrayList<>()
        List seen = new CopyOnWriteArrayList<>()
        PlaywrightCrawler crawler = new PlaywrightCrawler(options().minConcurrency(2).maxConcurrency(2).navigationTimeout(Duration.ofMillis(1500))
                .requestHandler({ ctx -> seen << ctx.hasResponse(); Thread.sleep(800) })
                .failedRequestHandler({ ctx, e -> failed << e }).build())
        crawler.browserPool().addListener([onBrowserLaunched: { c -> launched << c }] as BrowserPoolListener)

        when:
        crawler.run([RequestSource.of(site.url + "/a"), RequestSource.of(site.url + "/b"), RequestSource.of(site.url + "/slow"),
                     RequestSource.of(RequestOptions.builder(site.url + "/skip").skipNavigation(true).build())], EnqueueUrlsOptions.defaults())

        then:
        launched.size() >= 2
        failed.size() == 1
        failed[0] instanceof net.taptech.jcrawler.errors.RequestTimeoutException
        seen.count { it == false } == 1      // the skipNavigation request
        seen.size() == 3
    }
}
