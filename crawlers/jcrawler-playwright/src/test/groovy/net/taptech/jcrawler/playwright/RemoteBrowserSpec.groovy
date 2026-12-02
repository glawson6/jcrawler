package net.taptech.jcrawler.playwright

import com.microsoft.playwright.Browser
import com.microsoft.playwright.BrowserType
import com.microsoft.playwright.Playwright
import net.taptech.jcrawler.browser.pool.BrowserController
import net.taptech.jcrawler.browser.pool.BrowserPoolListener
import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.core.CrawlerScope
import spock.lang.Requires
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** Browser-backed: a Chromium started by the test with a DevTools port plays the "remote" browser. Run with -Pbrowser-tests. */
@Requires({ System.getProperty('jcrawler.browserTests') == 'true' })
@Timeout(240)
class RemoteBrowserSpec extends Specification {

    @Shared StaticSite site = new StaticSite()
    @Shared Playwright playwright
    @Shared Browser serverBrowser
    @Shared int devtoolsPort

    def setupSpec() {
        ServerSocket probe = new ServerSocket(0); devtoolsPort = probe.localPort; probe.close()
        playwright = Playwright.create()
        serverBrowser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true).setArgs(["--remote-debugging-port=${devtoolsPort}".toString()]))
    }

    def cleanupSpec() {
        serverBrowser?.close(); playwright?.close(); site.close()
    }

    def "a crawler attaches over CDP, crawls without launching a local browser and leaves the remote browser running"() {
        given:
        CrawlerScope scope = CrawlerScope.builder().name("remote-spec")
                .configuration(Configuration.builder().persistStorage(false).persistStateInterval(Duration.ofHours(1)).build()).build()
        List<String> titles = new CopyOnWriteArrayList<>()
        List<BrowserController> launched = new CopyOnWriteArrayList<>()
        PlaywrightCrawler crawler = new PlaywrightCrawler(PlaywrightCrawler.optionsBuilder().scope(scope).maxRequestRetries(0)
                .statusMessageLoggingInterval(Duration.ofHours(1)).maxConcurrency(1)
                .remoteBrowser(PlaywrightRemoteBrowserOptions.cdp("http://127.0.0.1:${devtoolsPort}"))
                .requestHandler({ ctx -> titles << ctx.onBrowserThread { ctx.page().title() } })
                .build())
        crawler.browserPool().addListener([onBrowserLaunched: { c -> launched << c }] as BrowserPoolListener)

        when:
        def stats = crawler.run([site.url + "/a", site.url + "/b"])
        crawler.destroy()

        then:
        stats.requestsSucceeded() == 2
        titles.toSet() == ["Page A", "Page B"].toSet()
        launched.size() >= 1
        launched.every { it.launchContext().isRemote() && !it.launchContext().fingerprint().isPresent() }
        launched[0].plugin().name() == "RemotePlaywrightPlugin"
        launched[0].browser().browser().isPresent()               // incognito-style pages on the remote browser
        serverBrowser.isConnected()                                // the remote browser outlives the crawler

        cleanup:
        scope.close()
    }

    def "remote options validate"() {
        when:
        PlaywrightRemoteBrowserOptions.builder(" ").build()

        then:
        thrown(IllegalArgumentException)

        when:
        PlaywrightPlugin.remote(PlaywrightRemoteBrowserOptions.cdp("http://127.0.0.1:1"), PlaywrightBrowserType.FIREFOX, Configuration.defaults())

        then:
        thrown(IllegalArgumentException)
    }
}
