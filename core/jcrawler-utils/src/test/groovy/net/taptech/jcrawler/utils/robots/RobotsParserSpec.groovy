package net.taptech.jcrawler.utils.robots

import java.time.Duration
import spock.lang.Specification

class RobotsParserSpec extends Specification {

    def "applies longest match with allow winning ties"() {
        given:
        RobotsParser parser = RobotsParser.parse("http://example.com/robots.txt", '''
            User-agent: *
            Disallow: /private/
            Allow: /private/public/
            Disallow: /tmp
            Allow: /tmp
            Disallow: /*.pdf$
        ''')

        expect:
        parser.isAllowed("http://example.com/private/a", "*") == Optional.of(false)
        parser.isAllowed("http://example.com/private/public/a", "*") == Optional.of(true)
        parser.isAllowed("http://example.com/tmp/x", "*") == Optional.of(true)
        parser.isAllowed("http://example.com/docs/file.pdf", "*") == Optional.of(false)
        parser.isAllowed("http://example.com/docs/file.pdfx", "*") == Optional.empty()
        parser.isAllowed("http://example.com/open", "*") == Optional.empty()
    }

    def "selects the most specific user agent group and falls back to the wildcard"() {
        given:
        RobotsParser parser = RobotsParser.parse("http://example.com/robots.txt", '''
            User-agent: *
            Disallow: /all/
            Crawl-delay: 10

            User-agent: Googlebot
            Disallow: /google/
            Crawl-delay: 1

            User-agent: Googlebot-Image
            Disallow: /images/
        ''')

        expect:
        parser.isAllowed("http://example.com/google/x", "Googlebot/2.1") == Optional.of(false)
        parser.isAllowed("http://example.com/all/x", "Googlebot/2.1") == Optional.empty()
        parser.isAllowed("http://example.com/all/x", "Mozilla/5.0") == Optional.of(false)
        parser.isAllowed("http://example.com/images/x", "googlebot-image") == Optional.of(false)
        parser.getCrawlDelay("Googlebot") == Optional.of(Duration.ofSeconds(1))
        parser.getCrawlDelay("Mozilla") == Optional.of(Duration.ofSeconds(10))
        parser.getCrawlDelay("Googlebot-Image") == Optional.of(Duration.ofSeconds(10))
    }

    def "a user agent line after rules starts a new group, consecutive ones share rules"() {
        given:
        RobotsParser parser = RobotsParser.parse("http://example.com/robots.txt", '''
            User-agent: a
            User-agent: b
            Disallow: /x
            User-agent: c
            Disallow: /y
        ''')

        expect:
        parser.isAllowed("http://example.com/x", "a") == Optional.of(false)
        parser.isAllowed("http://example.com/x", "b") == Optional.of(false)
        parser.isAllowed("http://example.com/y", "b") == Optional.empty()
        parser.isAllowed("http://example.com/y", "c") == Optional.of(false)
    }

    def "normalises percent-encoding and ignores other hosts"() {
        given:
        RobotsParser parser = RobotsParser.parse("http://example.com/robots.txt", "User-agent: *\nDisallow: /caf%C3%A9/\nDisallow: /a%2Fb")

        expect:
        parser.isAllowed("http://example.com/caf%c3%a9/x", "*") == Optional.of(false)
        parser.isAllowed("http://example.com/a%2Fb", "*") == Optional.of(false)
        parser.isAllowed("http://other.com/caf%C3%A9/x", "*") == Optional.empty()
    }

    def "collects sitemaps and ignores comments"() {
        given:
        RobotsParser parser = RobotsParser.parse("http://example.com/robots.txt", '''
            # a comment
            Sitemap: http://example.com/sitemap.xml # trailing
            User-agent: *
            Disallow: # empty disallow allows everything
        ''')

        expect:
        parser.getSitemaps() == ["http://example.com/sitemap.xml"]
        parser.isAllowed("http://example.com/anything", "*") == Optional.empty()
    }
}
