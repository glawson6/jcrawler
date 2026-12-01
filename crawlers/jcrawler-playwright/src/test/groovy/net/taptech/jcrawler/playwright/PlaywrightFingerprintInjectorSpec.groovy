package net.taptech.jcrawler.playwright

import net.taptech.jcrawler.browser.pool.Fingerprint
import net.taptech.jcrawler.browser.pool.StaticFingerprintProvider
import spock.lang.Specification

class PlaywrightFingerprintInjectorSpec extends Specification {

    static Fingerprint chrome() {
        new Fingerprint("chrome", "windows", "desktop",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                "Win32", ["en-US", "en"], 1920, 1080, 1920, 960, 8, 8,
                ["User-Agent": "ua", "Accept-Language": "en-US,en;q=0.9", "sec-ch-ua": '"Chromium";v="131"', "Accept-Encoding": "gzip"], Optional.of("Google Inc."))
    }

    def "the init script carries the fingerprint values and is well formed"() {
        when:
        String script = PlaywrightFingerprintInjector.initScript(chrome())

        then:
        script.contains("Chrome/131.0.0.0")
        script.contains("'platform', \"Win32\"")
        script.contains("'hardwareConcurrency', 8")
        script.contains("'deviceMemory', 8")
        script.contains("'webdriver', false")
        script.contains("userAgentData")
        script.contains("\"Windows\"")
        script.contains("'width', 1920")
        !script.contains("null")
        !script.contains("\${")
        script.count("{") == script.count("}")
        script.count("(") == script.count(")")
        script.count("[") == script.count("]")
    }

    def "firefox fingerprints get no chromium-only overrides"() {
        given:
        Fingerprint ff = new Fingerprint("firefox", "linux", "desktop", "Mozilla/5.0 (X11; Linux x86_64; rv:133.0) Gecko/20100101 Firefox/133.0",
                "Linux x86_64", ["en-US"], 1366, 768, 1366, 650, 4, 4, [:], Optional.of(""))

        when:
        String script = PlaywrightFingerprintInjector.initScript(ff)

        then:
        !script.contains("deviceMemory")
        !script.contains("userAgentData")
        script.contains("Firefox/133.0")
    }

    def "headers drop the ones the browser must own"() {
        expect:
        PlaywrightFingerprintInjector.headersFor(chrome()).keySet() == ["Accept-Language", "sec-ch-ua"] as Set
    }

    def "static provider fingerprints render for every browser kind"() {
        given:
        StaticFingerprintProvider provider = new StaticFingerprintProvider()

        expect:
        ["chromium", "firefox", "webkit"].every { name ->
            Fingerprint fp = provider.generate(name, Optional.empty(), 42L)
            String script = PlaywrightFingerprintInjector.initScript(fp)
            script.contains(fp.userAgent().split(" ")[0]) && script.count("{") == script.count("}")
        }
    }
}
