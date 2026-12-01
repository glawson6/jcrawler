package net.taptech.jcrawler.playwright

import net.taptech.jcrawler.config.Configuration
import spock.lang.Specification

import java.nio.file.Path
import java.time.Duration

class PlaywrightLaunchOptionsSpec extends Specification {

    def "defaults mirror Crawlee's launcher"() {
        when:
        PlaywrightLaunchOptions o = PlaywrightLaunchOptions.defaults()

        then:
        o.browser() == PlaywrightBrowserType.CHROMIUM
        o.headless().isEmpty()
        !o.useChrome()
        !o.useIncognitoPages()
        o.args().isEmpty()
        o.viewportWidth() == 1366
        o.viewportHeight() == 768
        o.resolveHeadless(Configuration.defaults())
        !o.resolveHeadless(Configuration.builder().headless(false).build())
        o.toBuilder().headless(false).build().resolveHeadless(Configuration.defaults()) == false
    }

    def "executable path resolution: explicit > chrome channel > image default"() {
        given:
        Configuration cfg = Configuration.builder().chromeExecutablePath(Path.of("/opt/chrome")).defaultBrowserPath(Path.of("/ms-playwright/chromium")).build()

        expect:
        PlaywrightLaunchOptions.builder().executablePath(Path.of("/x")).build().resolveExecutablePath(cfg).get() == Path.of("/x")
        PlaywrightLaunchOptions.builder().useChrome(true).build().resolveExecutablePath(cfg).get() == Path.of("/opt/chrome")
        PlaywrightLaunchOptions.defaults().resolveExecutablePath(cfg).get() == Path.of("/ms-playwright/chromium")
        PlaywrightLaunchOptions.defaults().resolveExecutablePath(Configuration.defaults()).isEmpty()
    }

    def "validation rejects bad viewports and timeouts"() {
        when:
        PlaywrightLaunchOptions.builder().viewport(0, 10).build()

        then:
        thrown(IllegalArgumentException)

        when:
        PlaywrightLaunchOptions.builder().timeout(Duration.ZERO).build()

        then:
        thrown(IllegalArgumentException)
    }

    def "proxy URLs become Playwright proxies with decoded credentials"() {
        when:
        def proxy = PlaywrightPlugin.toProxy("http://us%40er:p%3Ass@proxy.local:8080/")

        then:
        proxy.server == "http://proxy.local:8080"
        proxy.username == "us@er"
        proxy.password == "p:ss"
    }

    def "cookie mapping round-trips"() {
        given:
        def pw = new com.microsoft.playwright.options.Cookie("a", "1").setDomain("example.com").setPath("/").setExpires(1700000000d)
                .setHttpOnly(true).setSecure(true).setSameSite(com.microsoft.playwright.options.SameSiteAttribute.LAX)

        when:
        def bc = PlaywrightController.toBrowserCookie(pw)
        def back = PlaywrightController.toPlaywrightCookie(bc, "https://example.com/")

        then:
        bc.name() == "a" && bc.domain().get() == "example.com" && bc.sameSite().get() == "Lax" && bc.expires().get() == 1700000000d && bc.httpOnly() && bc.secure()
        back.domain == "example.com" && back.path == "/" && back.sameSite == com.microsoft.playwright.options.SameSiteAttribute.LAX && back.url == null
        PlaywrightController.toBrowserCookie(new com.microsoft.playwright.options.Cookie("s", "v").setExpires(-1d)).expires().isEmpty()
    }
}
