package net.taptech.jcrawler.playwright

import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.core.CrawlerScope
import net.taptech.jcrawler.proxy.ProxyConfiguration
import spock.lang.Requires
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** Browser-backed: the browser talks to the local forwarder, which adds the upstream credentials. Run with -Pbrowser-tests. */
@Requires({ System.getProperty('jcrawler.browserTests') == 'true' })
@Timeout(240)
class IgnoreProxyCertificateSpec extends Specification {

    def "with ignoreProxyCertificate the page is fetched through the forwarder and the upstream receives the credentials"() {
        given:
        StaticSite site = new StaticSite()
        StubUpstreamProxy upstream = new StubUpstreamProxy(true)
        CrawlerScope scope = CrawlerScope.builder().name("proxy-cert-spec")
                .configuration(Configuration.builder().persistStorage(false).persistStateInterval(Duration.ofHours(1)).build()).build()
        List<String> titles = new CopyOnWriteArrayList<>()
        List<PlaywrightBrowser> browsers = new CopyOnWriteArrayList<>()
        PlaywrightCrawler crawler = new PlaywrightCrawler(PlaywrightCrawler.optionsBuilder().scope(scope).maxRequestRetries(0)
                .statusMessageLoggingInterval(Duration.ofHours(1)).maxConcurrency(1)
                .proxyConfiguration(ProxyConfiguration.of([upstream.url("user:pw")]))
                .launchContext(PlaywrightLaunchOptions.builder().headless(true).ignoreProxyCertificate(true).build())
                .requestHandler({ ctx ->
                    browsers << (PlaywrightBrowser) ctx.lease().controller().browser()
                    titles << ctx.onBrowserThread { ctx.page().title() }
                })
                .build())

        when:
        def stats = crawler.run([site.url + "/a"])
        crawler.destroy()

        then:
        stats.requestsSucceeded() == 1
        titles == ["Page A"]
        !upstream.authorizations.isEmpty()
        upstream.authorizations.every { it == "Basic " + Base64.encoder.encodeToString("user:pw".bytes) }
        browsers[0].attachments().size() == 1
        browsers[0].attachments()[0] instanceof LocalProxyForwarder
        ((LocalProxyForwarder) browsers[0].attachments()[0]).isClosed()      // closed with the browser

        cleanup:
        scope.close(); upstream.close(); site.close()
    }
}
