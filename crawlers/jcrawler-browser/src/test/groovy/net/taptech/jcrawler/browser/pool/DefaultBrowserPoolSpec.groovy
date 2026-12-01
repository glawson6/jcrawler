package net.taptech.jcrawler.browser.pool

import net.taptech.jcrawler.basic.session.Session
import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.core.CrawlerScope
import net.taptech.jcrawler.errors.SessionException
import net.taptech.jcrawler.http.cookies.BrowserCookie
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration
import java.util.concurrent.CountDownLatch

import static net.taptech.jcrawler.browser.pool.FakeBrowsers.*

/** Ported from test/browser-pool/browser-pool.test.ts (the library-independent cases). */
@Timeout(60)
class DefaultBrowserPoolSpec extends Specification {

    CrawlerScope scope = CrawlerScope.builder().name("pool-spec")
            .configuration(Configuration.builder().persistStorage(false).persistStateInterval(Duration.ofHours(1)).build()).build()

    def cleanup() { scope.close() }

    DefaultBrowserPool pool(FakePlugin plugin, Closure configure = {}) {
        def b = BrowserPoolOptions.builder(plugin).retireInactiveBrowserAfter(Duration.ofHours(1)).closeInactiveBrowserAfter(Duration.ofHours(1))
        configure(b)
        new DefaultBrowserPool(b.build(), scope)
    }

    def "newPage launches a browser, reuses it while idle, and applies a fingerprint to a persistent context"() {
        given:
        FakePlugin plugin = new FakePlugin()
        def pool = pool(plugin)

        when:
        PageLease a = pool.newPage(NewPageOptions.none())
        a.close(Optional.empty())
        PageLease b = pool.newPage(NewPageOptions.none())

        then:
        plugin.launches.get() == 1
        a.page().browser.is(b.page().browser)
        a.page().closed
        a.page().fingerprintInjected
        plugin.browsers[0].launchOptions.userAgent instanceof String
        a.controller().launchContext().fingerprint().isPresent()
        pool.getPage(b.id()).isPresent()

        cleanup:
        pool.destroy()
    }

    def "a busy browser is skipped: concurrent pages go to separate browsers"() {
        given:
        FakePlugin plugin = new FakePlugin()
        def pool = pool(plugin)
        CountDownLatch release = new CountDownLatch(1)
        CountDownLatch started = new CountDownLatch(1)
        PageLease a = pool.newPage(NewPageOptions.none())
        Thread busy = Thread.startVirtualThread { a.run { started.countDown(); release.await(); null } }
        started.await()

        when:
        PageLease b = pool.newPage(NewPageOptions.none())

        then:
        plugin.launches.get() == 2
        !a.page().browser.is(b.page().browser)

        cleanup:
        release.countDown(); busy.join(); pool.destroy()
    }

    def "maxOpenBrowsers makes the pool wait until a browser is idle again"() {
        given:
        FakePlugin plugin = new FakePlugin()
        def pool = pool(plugin) { it.maxOpenBrowsers(1).maxOpenPagesPerBrowser(5) }
        PageLease a = pool.newPage(NewPageOptions.none())
        CountDownLatch release = new CountDownLatch(1)
        CountDownLatch started = new CountDownLatch(1)
        Thread busy = Thread.startVirtualThread { a.run { started.countDown(); release.await(); null } }
        started.await()
        List<PageLease> second = new java.util.concurrent.CopyOnWriteArrayList<>()
        Thread waiter = Thread.startVirtualThread { second << pool.newPage(NewPageOptions.none()) }

        when:
        Thread.sleep(400)

        then:
        second.isEmpty()                 // still waiting: the only browser is busy and no slot is free

        when:
        release.countDown(); busy.join(); waiter.join(10000)

        then:
        second.size() == 1
        plugin.launches.get() == 1
        a.page().browser.is(second[0].page().browser)

        cleanup:
        pool.destroy()
    }

    def "browsers retire after the page count and are closed once empty"() {
        given:
        FakePlugin plugin = new FakePlugin()
        def pool = pool(plugin) { it.retireBrowserAfterPageCount(2) }

        when:
        PageLease a = pool.newPage(NewPageOptions.none())
        PageLease b = pool.newPage(NewPageOptions.none())      // same (idle) browser → reaches the retire count

        then:
        plugin.launches.get() == 1
        pool.retiredBrowserControllers().size() == 1
        pool.activeBrowserControllers().isEmpty()

        when:
        PageLease c = pool.newPage(NewPageOptions.none())      // needs a fresh browser

        then:
        plugin.launches.get() == 2

        when:
        a.close(Optional.empty()); b.close(Optional.empty())
        waitUntil { plugin.browsers[0].closed }

        then:
        plugin.browsers[0].closed
        !plugin.browsers[1].closed

        cleanup:
        pool.destroy()
    }

    def "closing a page with a SessionException retires its browser; cookies are injected and extracted"() {
        given:
        FakePlugin plugin = new FakePlugin()
        def pool = pool(plugin)
        PageLease a = pool.newPage(NewPageOptions.none())

        when:
        pool.injectPageState(a, new BrowserCookies([new BrowserCookie("x", "1", Optional.of("example.com"), Optional.of("/"), Optional.empty(), false, false, Optional.empty())]))

        then:
        pool.extractPageState(a).cookies()*.name() == ["x"]

        when:
        a.close(Optional.of(new SessionException("blocked")))

        then:
        pool.retiredBrowserControllers().size() == 1
        a.isClosed()

        cleanup:
        pool.destroy()
    }

    def "incognito pages carry proxy and fingerprint options; session proxies are honoured"() {
        given:
        FakePlugin plugin = new FakePlugin(true)
        def pool = pool(plugin)
        Session session = new Session(Session.Options.builder().proxyInfo(net.taptech.jcrawler.proxy.ProxyInfo.parse("http://user:pw@proxy.local:8080")).build())

        when:
        PageLease a = pool.newPage(NewPageOptions.forSession("p1", session))

        then:
        a.page().options.proxy == "http://user:pw@proxy.local:8080"
        a.page().options.userAgent instanceof String
        a.controller().proxyUrl().get() == "http://user:pw@proxy.local:8080"

        cleanup:
        pool.destroy()
    }

    def "destroy closes every browser and worker"() {
        given:
        FakePlugin plugin = new FakePlugin()
        def pool = pool(plugin)
        pool.newPage(NewPageOptions.none())

        when:
        pool.destroy()

        then:
        plugin.browsers.every { it.closed }
        pool.openBrowserCount() == 0

        when:
        pool.newPage(NewPageOptions.none())

        then:
        thrown(IllegalStateException)
    }

    private static void waitUntil(Closure<Boolean> c) {
        long deadline = System.currentTimeMillis() + 10000
        while (!c.call()) { if (System.currentTimeMillis() > deadline) throw new AssertionError("timeout"); Thread.sleep(20) }
    }
}
