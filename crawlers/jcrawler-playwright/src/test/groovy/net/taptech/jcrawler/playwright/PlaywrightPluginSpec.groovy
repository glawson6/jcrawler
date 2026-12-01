package net.taptech.jcrawler.playwright

import net.taptech.jcrawler.browser.pool.BrowserController
import net.taptech.jcrawler.browser.pool.LaunchContext
import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.http.cookies.BrowserCookie
import spock.lang.Requires
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.Timeout

/** Browser-backed: run with -Pbrowser-tests. */
@Requires({ System.getProperty('jcrawler.browserTests') == 'true' })
@Timeout(180)
class PlaywrightPluginSpec extends Specification {

    @Shared
    StaticSite site = new StaticSite()

    def cleanupSpec() {
        site.close()
    }

    def "launch, page, cookies and close all run on the worker thread (incognito=#incognito)"() {
        given:
        PlaywrightPlugin plugin = new PlaywrightPlugin(PlaywrightLaunchOptions.builder().headless(true).useIncognitoPages(incognito).build(), Configuration.defaults())
        BrowserController controller = plugin.createController()
        LaunchContext ctx = plugin.createLaunchContext("t1", Optional.empty(), Optional.empty())

        when:
        PlaywrightBrowser browser = controller.worker().run { plugin.launch(ctx, controller.worker()) }
        controller.assignBrowser(browser, ctx)
        controller.activate()
        def page = controller.newPage(incognito ? Optional.of(plugin.newPageOptions(Optional.empty(), false, Optional.empty())) : Optional.empty())
        String title = controller.worker().run { page.navigate(site.url + "/cookie"); page.title() }
        List<BrowserCookie> cookies = controller.getCookies(page)
        controller.setCookies(page, [new BrowserCookie("manual", "x", Optional.of("127.0.0.1"), Optional.of("/"), Optional.empty(), false, false, Optional.empty())])
        List<BrowserCookie> after = controller.getCookies(page)

        then:
        browser.isPersistent() == !incognito
        browser.isConnected()
        title == "Cookie"
        cookies*.name() == ["tracked"]
        after*.name().toSet() == ["tracked", "manual"].toSet()
        controller.activePages() == 1

        when:
        controller.worker().run { page.close(); null }
        Thread.sleep(200)

        then:
        controller.activePages() == 0

        when:
        controller.close()

        then:
        !browser.isConnected()
        controller.worker().isClosed()

        where:
        incognito << [false, true]
    }
}
