package net.taptech.jcrawler.utils.sitemap

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPOutputStream
import net.taptech.jcrawler.utils.fetch.JdkUrlFetcher
import net.taptech.jcrawler.utils.fetch.TestHttpServer
import net.taptech.jcrawler.utils.url.EnqueueStrategy
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

/** Ported from test/utils/sitemap.test.ts. */
class SitemapParserSpec extends Specification {

    @Shared @AutoCleanup TestHttpServer server = new TestHttpServer()
    @Shared @AutoCleanup TestHttpServer other = new TestHttpServer("localhost")
    @Shared ParseOptions options

    static final String CHILD = '''<?xml version="1.0" encoding="UTF-8"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
<url><loc>ORIGIN/</loc><lastmod>2005-02-03</lastmod><changefreq>monthly</changefreq><priority>0.8</priority></url>
<url><loc>ORIGIN/catalog?item=12&amp;desc=vacation_hawaii</loc><changefreq>weekly</changefreq></url>
<url><loc>ORIGIN/catalog?item=73&amp;desc=vacation_new_zealand</loc><lastmod>2004-12-23</lastmod><changefreq>weekly</changefreq></url>
<url><loc>ORIGIN/catalog?item=74&amp;desc=vacation_newfoundland</loc><lastmod>2004-12-23T18:00:15+00:00</lastmod><priority>0.3</priority></url>
<url><loc>ORIGIN/catalog?item=83&amp;desc=vacation_usa</loc><lastmod>2004-11-23</lastmod></url>
</urlset>'''

    static byte[] gzip(String content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        new GZIPOutputStream(out).withStream { it.write(content.getBytes(StandardCharsets.UTF_8)) }
        out.toByteArray()
    }

    Set<String> childUrls() {
        ["${o}/", "${o}/catalog?item=12&desc=vacation_hawaii", "${o}/catalog?item=73&desc=vacation_new_zealand",
         "${o}/catalog?item=74&desc=vacation_newfoundland", "${o}/catalog?item=83&desc=vacation_usa"].collect { it.toString() } as Set
    }

    String getO() { server.origin() }

    def setupSpec() {
        String o = server.origin()
        String child = CHILD.replace("ORIGIN", o)
        server.text("/sitemap_child.xml", child)
        server.text("/sitemap_child_2.xml", child)
        server.bytes("/sitemap_child.xml.gz", gzip(child))
        server.bytes("/invalid_sitemap_child.xml.gz", Arrays.copyOf(gzip(child), 40))
        server.bytes("/sneakily_gzipped_sitemap.xml", gzip(child))
        server.text("/non_gzipped_sitemap.xml.gz", '''<?xml version="1.0" encoding="UTF-8"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
<url><loc>ORIGIN/catalog?item=80&amp;desc=vacation_turkey</loc><lastmod>2004-11-23</lastmod></url>
<url><loc>ORIGIN/catalog?item=81&amp;desc=vacation_maledives</loc><lastmod>2004-11-23</lastmod></url>
</urlset>'''.replace("ORIGIN", o))
        server.text("/sitemap_parent.xml", """<?xml version="1.0" encoding="UTF-8"?>
<sitemapindex xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
<sitemap><loc>${o}/sitemap_child.xml</loc><lastmod>2004-12-23</lastmod></sitemap>
<sitemap><loc>${o}/sitemap_child_2.xml?from=94937939985&amp;to=1318570721404</loc><lastmod>2004-12-23</lastmod></sitemap>
</sitemapindex>""")
        server.text("/sitemap_parent_pretty.xml", """<?xml version="1.0" encoding="UTF-8"?>
<sitemapindex xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
<sitemap><loc>
    ${o}/sitemap_child.xml
</loc><lastmod>
    2004-12-23
</lastmod></sitemap>
</sitemapindex>""")
        server.text("/sitemap_parent_with_malformed_child.xml", """<?xml version="1.0" encoding="UTF-8"?>
<sitemapindex xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
<sitemap><loc>${o}/not_actual_xml.xml</loc></sitemap>
<sitemap><loc>${o}/sitemap_child.xml</loc></sitemap>
</sitemapindex>""")
        server.text("/not_actual_xml.xml", '<HTML><HEAD><meta http-equiv="content-type" content="text/html;charset=utf-8"><TITLE>301 Moved</TITLE></HEAD><BODY><H1>301 Moved</H1>The document has moved<A HREF="https://ads.google.com/home/">here</A>.</BODY></HTML>')
        server.text("/sitemap_cdata.xml", """<?xml version="1.0" encoding="UTF-8"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9"><url><loc><![CDATA[${o}/catalog]]></loc></url></urlset>""")
        server.text("/sitemap_cdata_pretty.xml", """<?xml version="1.0" encoding="UTF-8"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9"><url><loc>
    <![CDATA[${o}/catalog]]>
</loc></url></urlset>""")
        server.text("/sitemap_pretty.xml", """<?xml version="1.0" encoding="UTF-8"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9"><url><loc>
    ${o}/catalog?item=80&amp;desc=vacation_turkey
</loc><lastmod>
    2005-02-03
</lastmod><changefreq>

    monthly
</changefreq><priority>
    0.8
</priority></url></urlset>""")
        server.text("/sitemap.xml", """<?xml version="1.0" encoding="UTF-8"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
<url><loc>${o}/catalog?item=80&amp;desc=vacation_turkey</loc><lastmod>2004-11-23</lastmod></url>
<url><loc>${o}/catalog?item=81&amp;desc=vacation_maledives</loc><lastmod>2004-11-23</lastmod></url>
</urlset>""")
        server.text("/sitemap.txt", "${o}/catalog?item=78&desc=vacation_crete\n${o}/catalog?item=79&desc=vacation_somalia\n")
        server.text("/prefixed.xml", """<?xml version="1.0" encoding="UTF-8"?>
<ns0:urlset xmlns:ns0="http://www.sitemaps.org/schemas/sitemap/0.9" xmlns:image="http://www.google.com/schemas/sitemap-image/1.1">
<ns0:url><ns0:loc>${o}/prefixed</ns0:loc><image:image><image:loc>${o}/image.png</image:loc></image:image></ns0:url>
</ns0:urlset>""")
        server.text("/cross_host_urls.xml", """<?xml version="1.0" encoding="UTF-8"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
<url><loc>${o}/local-page</loc></url>
<url><loc>http://other.test/cross-page</loc></url>
</urlset>""")
        server.text("/cross_host_index.xml", """<?xml version="1.0" encoding="UTF-8"?>
<sitemapindex xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
<sitemap><loc>${other.origin()}/child.xml</loc></sitemap>
</sitemapindex>""")
        server.text("/bad_schemes.xml", """<?xml version="1.0" encoding="UTF-8"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
<url><loc>${o}/ok</loc></url>
<url><loc>mailto:foo@bar.com</loc></url>
<url><loc>javascript:alert(1)</loc></url>
<url><loc>ftp://example.com/file.txt</loc></url>
</urlset>""")
        other.text("/child.xml", """<?xml version="1.0" encoding="UTF-8"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9"><url><loc>${other.origin()}/child-page</loc></url></urlset>""")
        options = ParseOptions.builder().fetcher(new JdkUrlFetcher()).sitemapRetries(0).build()
    }

    def "extracts urls from sitemaps"() {
        expect:
        Sitemap.load("${o}/sitemap_child.xml", options).urls() as Set == childUrls()
    }

    def "extracts metadata from sitemaps"() {
        when:
        List<SitemapEntry> items = SitemapParser.parseAll([SitemapSource.remote("${o}/sitemap_child.xml")], options)

        then:
        items.size() == 5
        items.find { it.loc() == "${o}/" }.with {
            it.priority() == Optional.of(0.8d) && it.changefreq() == Optional.of("monthly") && it.lastmod() == Optional.of("2005-02-03")
                    && it.originSitemapUrl() == "${o}/sitemap_child.xml"
        }
    }

    def "extracts urls from gzipped sitemaps"() {
        expect:
        Sitemap.load("${o}/sitemap_child.xml.gz", options).urls() as Set == childUrls()
        Sitemap.load("${o}/sneakily_gzipped_sitemap.xml", options).urls() as Set == childUrls()
    }

    def "identifies incorrect gzipped sitemaps as malformed"() {
        expect:
        Sitemap.load("${o}/invalid_sitemap_child.xml.gz", options).urls() == []
    }

    def "handles a non-gzipped file with a gz extension"() {
        expect:
        Sitemap.load("${o}/non_gzipped_sitemap.xml.gz", options).urls().size() == 2
    }

    def "follows links in sitemap indexes"() {
        expect:
        Sitemap.load("${o}/sitemap_parent.xml", options).urls() as Set == childUrls()
        Sitemap.load("${o}/sitemap_parent_pretty.xml", options).urls() as Set == childUrls()
    }

    def "fetches a sitemap listed both directly and in a sitemap index only once"() {
        given:
        int before = server.hits("/sitemap_child.xml")

        when:
        Sitemap.load(["${o}/sitemap_parent.xml", "${o}/sitemap_child.xml"].collect { it.toString() }, options)

        then:
        server.hits("/sitemap_child.xml") - before == 1
    }

    def "a malformed child does not break the index"() {
        expect:
        Sitemap.load("${o}/sitemap_parent_with_malformed_child.xml", options).urls() as Set == childUrls()
    }

    def "handles CDATA and pretty-printed values"() {
        expect:
        Sitemap.load("${o}/sitemap_cdata.xml", options).urls() == ["${o}/catalog"]
        Sitemap.load("${o}/sitemap_cdata_pretty.xml", options).urls() == ["${o}/catalog"]
        SitemapParser.parseAll([SitemapSource.remote("${o}/sitemap_pretty.xml")], options)[0].with {
            it.loc() == "${o}/catalog?item=80&desc=vacation_turkey" && it.lastmod() == Optional.of("2005-02-03") &&
                    it.changefreq() == Optional.of("monthly") && it.priority() == Optional.of(0.8d)
        }
    }

    def "parses plain-text sitemaps"() {
        expect:
        Sitemap.load("${o}/sitemap.txt", options).urls() ==
                ["${o}/catalog?item=78&desc=vacation_crete", "${o}/catalog?item=79&desc=vacation_somalia"]
    }

    def "tryCommonNames loads sitemap.xml and sitemap.txt"() {
        expect:
        Sitemap.tryCommonNames("${o}/some/page?x=1", options).urls().size() == 4
    }

    def "handles prefixed sitemap namespaces and ignores other namespaces"() {
        expect:
        Sitemap.load("${o}/prefixed.xml", options).urls() == ["${o}/prefixed"]
    }

    def "parses raw XML strings and follows nested sitemaps"() {
        expect:
        Sitemap.fromXmlString("""<?xml version="1.0" encoding="UTF-8"?>
<sitemapindex xmlns="http://www.sitemaps.org/schemas/sitemap/0.9"><sitemap><loc>${o}/sitemap_child.xml</loc></sitemap></sitemapindex>""",
                options).urls() as Set == childUrls()
        SitemapParser.parseAll([SitemapSource.raw("<urlset><url><loc>http://x.com/a</loc></url></urlset>")], options)[0]
                .originSitemapUrl().startsWith("raw://")
    }

    def "emits nested sitemaps when asked"() {
        when:
        Iterator<SitemapItem> it = SitemapParser.parse([SitemapSource.remote("${o}/sitemap_parent.xml")],
                options.toBuilder().emitNestedSitemaps(true).build())
        List<SitemapItem> items = []
        while (it.hasNext()) { items << it.next() }

        then:
        items.count { it instanceof SitemapItem.NestedSitemap } == 2
        items.count { it instanceof SitemapItem.Url } == 10
    }

    def "respects maxDepth and the nested sitemap filter"() {
        expect:
        Sitemap.load("${o}/sitemap_parent.xml", options.toBuilder().maxDepth(0).build()).urls() == []
        Sitemap.load("${o}/sitemap_parent.xml", options.toBuilder().nestedSitemapFilter({ String u -> u.contains("child_2") }).build()).urls().size() == 5
    }

    def "drops cross-host URL entries and nested sitemaps under the default strategy"() {
        expect:
        Sitemap.load("${o}/cross_host_urls.xml", options).urls() == ["${o}/local-page"]
        Sitemap.load("${o}/cross_host_index.xml", options).urls() == []
        other.hits("/child.xml") == 0
        Sitemap.load("${o}/cross_host_index.xml", options.toBuilder().enqueueStrategy(EnqueueStrategy.ALL).build()).urls() ==
                ["${other.origin()}/child-page"]
    }

    def "drops non-http(s) schemes"() {
        expect:
        Sitemap.load("${o}/bad_schemes.xml", options).urls() == ["${o}/ok"]
    }

    def "returns an empty sitemap for missing files"() {
        expect:
        Sitemap.load("${o}/does-not-exist.xml", options).urls() == []
    }

    def "discovers sitemaps from robots.txt, sitemap-like URLs and well-known paths"() {
        given:
        TestHttpServer site = new TestHttpServer()
        site.text("/robots.txt", "Sitemap: ${site.origin()}/from-robots.xml\nSitemap: http://cross.test/x.xml")
                .text("/sitemap.xml", "<urlset/>")
                .text("/sitemap_index.xml", "<sitemapindex/>")
        SitemapDiscovery.DiscoveryOptions discovery = SitemapDiscovery.DiscoveryOptions.of(new JdkUrlFetcher())

        expect:
        SitemapDiscovery.discoverValidSitemaps(["${site.origin()}/page?x=1".toString()], discovery) ==
                ["${site.origin()}/from-robots.xml", "http://cross.test/x.xml", "${site.origin()}/sitemap.xml", "${site.origin()}/sitemap_index.xml"]
        SitemapDiscovery.discoverValidSitemaps(["${site.origin()}/my-sitemap.xml.gz".toString()], discovery) ==
                ["${site.origin()}/from-robots.xml", "http://cross.test/x.xml", "${site.origin()}/my-sitemap.xml.gz"]

        cleanup:
        site.close()
    }
}
