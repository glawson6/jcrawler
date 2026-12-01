package net.taptech.jcrawler.utils.robots

import java.time.Duration
import net.taptech.jcrawler.utils.fetch.FetchOptions
import net.taptech.jcrawler.utils.fetch.JdkUrlFetcher
import net.taptech.jcrawler.utils.fetch.TestHttpServer
import net.taptech.jcrawler.utils.url.EnqueueStrategy
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

/** Ported from test/utils/robots.test.ts. */
class RobotsTxtFileSpec extends Specification {

    @Shared @AutoCleanup TestHttpServer server = new TestHttpServer()
    @Shared JdkUrlFetcher fetcher = new JdkUrlFetcher()

    def setupSpec() {
        server.text("/robots.txt", ['User-agent: *', 'Disallow: *deny_all/', 'crawl-delay: 10',
                                    'User-agent: Googlebot', 'Disallow: *deny_googlebot/', 'crawl-delay: 1',
                                    'user-agent: Mozilla', 'crawl-delay: 2',
                                    "sitemap: ${server.origin()}/sitemap_1.xml", "sitemap: ${server.origin()}/sitemap_2.xml"].join('\n'))
    }

    def "generates the correct robots.txt URL"() {
        expect:
        RobotsTxtFetcher.robotsUrlFor("http://not-exists.com/nested/index.html?x=1") == "http://not-exists.com/robots.txt"
        !RobotsTxtFetcher.find(server.url("/nested/index.html"), fetcher, Duration.ofSeconds(5)).getSitemaps().isEmpty()
    }

    def "parses allow/deny directives from robots.txt"() {
        when:
        RobotsTxtFile robots = RobotsTxtFetcher.find(server.url("/robots.txt"), fetcher, Duration.ofSeconds(5))

        then:
        robots.isAllowed('https://crawlee.dev')
        robots.isAllowed(server.url('/something/page.html'))
        robots.isAllowed(server.url('/deny_googlebot/page.html'))
        !robots.isAllowed(server.url('/deny_all/page.html'))
        !robots.isAllowed(server.url('/deny_googlebot/page.html'), 'Googlebot')
        robots.getCrawlDelay() == Optional.of(Duration.ofSeconds(10))
        robots.getCrawlDelay('Mozilla') == Optional.of(Duration.ofSeconds(2))
    }

    def "extracts sitemap urls"() {
        expect:
        RobotsTxtFetcher.find(server.url("/robots.txt"), fetcher, Duration.ofSeconds(5)).getSitemaps() ==
                [server.url("/sitemap_1.xml"), server.url("/sitemap_2.xml")]
    }

    def "treats an unavailable robots.txt (HTTP #status) as allow-all"() {
        given:
        TestHttpServer local = new TestHttpServer().text("/robots.txt", "User-agent: *\nDisallow: /", status)

        when:
        RobotsTxtFile robots = RobotsTxtFetcher.find(local.url("/some/page.html"), fetcher, Duration.ofSeconds(5))

        then:
        robots.isAllowed(local.url("/some/page.html"))
        robots.getSitemaps() == []
        robots.getCrawlDelay().isEmpty()

        cleanup:
        local.close()

        where:
        status << [401, 403, 404, 410]
    }

    def "treats an unreachable robots.txt (HTTP #status) as disallow-all"() {
        given:
        TestHttpServer local = new TestHttpServer().text("/robots.txt", "User-agent: *\nAllow: /", status)

        when:
        RobotsTxtFile robots = RobotsTxtFetcher.find(local.url("/some/page.html"), fetcher, Duration.ofSeconds(5))

        then:
        !robots.isAllowed(local.url("/some/page.html"))
        robots.getSitemaps() == []
        robots.getCrawlDelay().isEmpty()

        cleanup:
        local.close()

        where:
        status << [500, 503]
    }

    def "still fails on other non-2xx responses"() {
        given:
        TestHttpServer local = new TestHttpServer().text("/robots.txt", "", 304)

        when:
        RobotsTxtFetcher.find(local.url("/"), fetcher, Duration.ofSeconds(5))

        then:
        IOException e = thrown()
        e.message.contains("HTTP 304")

        cleanup:
        local.close()
    }

    def "respects the timeout"() {
        given:
        TestHttpServer slow = new TestHttpServer().text("/robots.txt", "User-agent: *", 200, [:], 3000)

        when:
        long start = System.currentTimeMillis()
        RobotsTxtFetcher.find(slow.url("/robots.txt"), fetcher, FetchOptions.get(Duration.ofMillis(300)))

        then:
        thrown(IOException)
        System.currentTimeMillis() - start < 2500

        cleanup:
        slow.close()
    }

    def "drops cross-host and non-http(s) sitemap directives under the default same-hostname strategy"() {
        given:
        RobotsTxtFile robots = RobotsTxtFile.from('http://not-exists.com/robots.txt', ['User-agent: *',
                'Sitemap: http://not-exists.com/legit.xml', 'Sitemap: http://other.test/cross.xml',
                'Sitemap: mailto:foo@bar.com', 'Sitemap: ftp://not-exists.com/cross.xml'].join('\n'))

        expect:
        robots.getSitemaps() == ['http://not-exists.com/legit.xml']
        robots.getSitemaps(EnqueueStrategy.ALL) as Set == ['http://not-exists.com/legit.xml', 'http://other.test/cross.xml'] as Set
        robots.sitemapUrls().size() == 4
    }

    def "getSitemaps does not throw when the robots.txt url is not absolute"() {
        when:
        RobotsTxtFile robots = RobotsTxtFile.from('not-exists.com/robots.txt', 'Sitemap: http://not-exists.com/legit.xml')

        then:
        robots.getSitemaps() == []
    }

    def "parses allow/deny directives from explicitly provided robots.txt contents"() {
        given:
        RobotsTxtFile robots = RobotsTxtFile.from('http://not-exists.com/robots.txt', '''User-agent: *',
Disallow: *deny_all/
crawl-delay: 10
User-agent: Googlebot
Disallow: *deny_googlebot/''')

        expect:
        robots.isAllowed('http://not-exists.com/something/page.html')
        robots.isAllowed('http://not-exists.com/deny_googlebot/page.html')
        !robots.isAllowed('http://not-exists.com/deny_googlebot/page.html', 'Googlebot')
        // The malformed first line (`User-agent: *',`) means the wildcard group is really named `*',`.
        robots.isAllowed('http://not-exists.com/deny_all/page.html')
    }
}
