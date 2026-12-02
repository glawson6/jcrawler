package net.taptech.jcrawler.playwright

import net.taptech.jcrawler.browser.NavigationOptions
import net.taptech.jcrawler.browser.pool.BrowserPool
import spock.lang.Specification

import java.time.Duration

class PlaywrightCrawlerOptionsSpec extends Specification {

    def "launchContext.proxyUrl is rejected"() {
        when:
        PlaywrightCrawler.optionsBuilder().launchContext(PlaywrightLaunchOptions.builder().proxyUrl("http://p:1").build()).requestHandler({ ctx -> }).build()

        then:
        IllegalArgumentException e = thrown()
        e.message.contains("proxyConfiguration")
    }

    def "an injected browserPool cannot be combined with headless or launchContext"() {
        given:
        BrowserPool pool = Mock(BrowserPool)

        when:
        PlaywrightCrawler.optionsBuilder().browserPool(pool).headless(true).requestHandler({ ctx -> }).build()

        then:
        thrown(IllegalArgumentException)

        when:
        PlaywrightCrawler.optionsBuilder().browserPool(pool).launchContext(PlaywrightLaunchOptions.defaults()).requestHandler({ ctx -> }).build()

        then:
        thrown(IllegalArgumentException)

        when:
        def ok = PlaywrightCrawler.optionsBuilder().browserPool(pool).requestHandler({ ctx -> }).build()

        then:
        ok.browser().browserPool().isPresent()
        !ok.launchContextConfigured()
    }

    def "defaults: 60 s navigation timeout, cookies saved, chromium launch context"() {
        when:
        def o = PlaywrightCrawler.optionsBuilder().requestHandler({ ctx -> }).build()

        then:
        o.browser().navigationTimeout() == Duration.ofSeconds(60)
        o.browser().saveResponseCookies()
        o.launchContext().browser() == PlaywrightBrowserType.CHROMIUM
    }

    def "navigation options map onto Playwright navigate options"() {
        when:
        def nav = PlaywrightCrawler.toNavigateOptions(new NavigationOptions(Duration.ofSeconds(7)).waitUntil(NavigationOptions.WaitUntil.NETWORKIDLE).referer("https://r.test/"))

        then:
        nav.timeout == 7000d
        nav.waitUntil == com.microsoft.playwright.options.WaitUntilState.NETWORKIDLE
        nav.referer == "https://r.test/"
    }

    def "remoteBrowser cannot be combined with launchContext, headless or an injected pool"() {
        when:
        PlaywrightCrawler.optionsBuilder().remoteBrowser(PlaywrightRemoteBrowserOptions.playwright("ws://127.0.0.1:1/x"))
                .launchContext(PlaywrightLaunchOptions.defaults()).build()

        then:
        thrown(IllegalArgumentException)

        when:
        PlaywrightCrawler.optionsBuilder().remoteBrowser(PlaywrightRemoteBrowserOptions.playwright("ws://127.0.0.1:1/x")).headless(true).build()

        then:
        thrown(IllegalArgumentException)

        when:
        def ok = PlaywrightCrawler.optionsBuilder().remoteBrowser(PlaywrightRemoteBrowserOptions.cdp("http://127.0.0.1:9222")).build()

        then:
        ok.remoteBrowser().get().protocol() == PlaywrightRemoteBrowserOptions.Protocol.CDP
    }

    def "ignoreProxyCertificate is carried by the launch options and implies browser-per-proxy"() {
        given:
        def plugin = new PlaywrightPlugin(PlaywrightLaunchOptions.builder().ignoreProxyCertificate(true).build(), net.taptech.jcrawler.config.Configuration.defaults())

        expect:
        plugin.ignoreProxyCertificate()
        plugin.browserPerProxy()
        plugin.createLaunchContext("x", Optional.of("http://u:p@proxy:1"), Optional.empty()).ignoreProxyCertificate()
        !new PlaywrightPlugin(PlaywrightLaunchOptions.defaults(), net.taptech.jcrawler.config.Configuration.defaults()).browserPerProxy()
    }
}
