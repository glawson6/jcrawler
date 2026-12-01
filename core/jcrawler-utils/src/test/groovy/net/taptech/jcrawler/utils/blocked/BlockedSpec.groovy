package net.taptech.jcrawler.utils.blocked

import org.jsoup.Jsoup
import org.jsoup.select.QueryParser
import spock.lang.Specification

class BlockedSpec extends Specification {

    def "every retry selector is a valid jsoup selector"() {
        expect:
        Blocked.RETRY_CSS_SELECTORS.every { QueryParser.parse(it) != null }
        Blocked.RETRY_CSS_SELECTORS.size() == 5
    }

    def "selectors match the pages they describe"() {
        given:
        def cloudflare = Jsoup.parse('<div id="turnstile-wrapper"><iframe src="https://challenges.cloudflare.com/x"></iframe></div>')
        def waf = Jsoup.parse('<html><head><script src="https://x.awswaf.com/abc/challenge.js"></script></head><body><div id="challenge-container"></div></body></html>')
        def plain = Jsoup.parse('<html><head><script src="https://x.awswaf.com/abc/challenge.js"></script></head><body><div><div id="challenge-container"></div></div></body></html>')

        expect:
        Blocked.RETRY_CSS_SELECTORS.any { !cloudflare.select(it).isEmpty() }
        Blocked.AWS_WAF_RETRY_CSS_SELECTORS.any { !waf.select(it).isEmpty() }
        Blocked.AWS_WAF_RETRY_CSS_SELECTORS.every { plain.select(it).isEmpty() }
    }

    def "recognises proxy errors"() {
        expect:
        Blocked.isProxyError("read ECONNRESET")
        Blocked.isProxyError("java.net.ConnectException: Connection refused")
        !Blocked.isProxyError("404 Not Found")
        !Blocked.isProxyError(null)
    }
}
