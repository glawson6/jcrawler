package net.taptech.jcrawler.basic.loaders

import com.sun.net.httpserver.HttpServer
import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.core.CrawlerScope
import net.taptech.jcrawler.request.Readiness
import net.taptech.jcrawler.request.Request
import net.taptech.jcrawler.storage.KeyValueStore
import net.taptech.jcrawler.storage.StorageIdentifier
import net.taptech.jcrawler.utils.glob.UrlPattern
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream

/** Covers packages/basic-crawler/src/internals/sitemap-request-loader.ts against a local HTTP server. */
@Timeout(60)
class SitemapRequestLoaderSpec extends Specification {

    CrawlerScope scope = CrawlerScope.builder().name("sitemap-spec")
            .configuration(Configuration.builder().persistStorage(false).persistStateInterval(Duration.ofHours(1)).build()).build()
    HttpServer server
    String base
    AtomicInteger hits = new AtomicInteger()
    volatile long delayMillis = 0

    def setup() {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
        base = "http://127.0.0.1:${server.address.port}"
        server.createContext("/") { ex ->
            hits.incrementAndGet()
            if (delayMillis > 0) Thread.sleep(delayMillis)
            String path = ex.requestURI.path
            byte[] body
            if (path == "/sitemap-index.xml") {
                body = """<?xml version="1.0" encoding="UTF-8"?>
<sitemapindex xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
  <sitemap><loc>${base}/a.xml</loc></sitemap>
  <sitemap><loc>${base}/b.xml.gz</loc></sitemap>
  <sitemap><loc>${base}/sitemap-index.xml</loc></sitemap>
</sitemapindex>""".bytes
            } else if (path == "/a.xml") {
                body = urlset((1..5).collect { "${base}/a/${it}" } + ["${base}/shared", "https://other.example/x"]).bytes
            } else if (path == "/b.xml.gz") {
                ByteArrayOutputStream bos = new ByteArrayOutputStream()
                new GZIPOutputStream(bos).withStream { it.write(urlset((1..5).collect { "${base}/b/${it}" } + ["${base}/shared"]).bytes) }
                body = bos.toByteArray()
                ex.responseHeaders.add("Content-Type", "application/gzip")
            } else {
                ex.sendResponseHeaders(404, -1); ex.close(); return
            }
            if (path.endsWith(".xml")) ex.responseHeaders.add("Content-Type", "application/xml")
            ex.sendResponseHeaders(200, body.length)
            ex.responseBody.write(body)
            ex.close()
        }
        server.start()
    }

    def cleanup() {
        server.stop(0)
        scope.close()
    }

    static String urlset(List<String> urls) {
        '<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\n' +
                urls.collect { "  <url><loc>${it}</loc></url>" }.join("\n") + "\n</urlset>"
    }

    SitemapRequestLoader.Options.Builder options() {
        SitemapRequestLoader.Options.builder("${base}/sitemap-index.xml".toString()).persistenceEnabled(false)
    }

    static List<String> drain(SitemapRequestLoader loader) {
        List<String> urls = []
        while (true) {
            Optional<Request> r = loader.fetchNextRequest()
            if (r.isEmpty()) break
            urls << r.get().url()
            loader.markRequestAsHandled(r.get())
        }
        return urls
    }

    def "loads nested sitemaps (plain and gzip), dedupes within a sitemap, filters by strategy, and finishes"() {
        given:
        SitemapRequestLoader loader = SitemapRequestLoader.open(options().build(), scope)

        when:
        List<String> urls = drain(loader)

        then: "a URL listed by two sitemaps is emitted by both (the request queue dedupes by uniqueKey, as in Crawlee)"
        urls.size() == 12
        urls.count { it == "${base}/shared".toString() } == 2
        !urls.any { it.contains("other.example") }
        urls.every { it.startsWith(base) }
        loader.sitemapFullyLoaded
        loader.getHandledCount() == 12
        loader.getPendingCount() == 0
        loader.getTotalCount() == 12
        loader.checkReadiness() instanceof Readiness.Finished
        loader.fetchNextRequest().isEmpty()
        hits.get() == 3

        cleanup:
        loader.teardown()
    }

    def "include and exclude patterns filter the emitted URLs"() {
        given:
        SitemapRequestLoader loader = SitemapRequestLoader.open(options()
                .include(UrlPattern.glob("**/a/**"), UrlPattern.glob("**/b/**"))
                .exclude(UrlPattern.regex("/b/[12]\$"))
                .build(), scope)

        when:
        List<String> urls = drain(loader)

        then:
        urls.size() == 8
        urls.count { it.contains("/a/") } == 5
        urls.count { it.contains("/b/") } == 3

        cleanup:
        loader.teardown()
    }

    def "the buffer applies back-pressure and readiness moves ready -> waiting -> finished"() {
        given:
        SitemapRequestLoader loader = SitemapRequestLoader.open(options().maxBufferSize(2).build(), scope)

        when:
        Thread.sleep(500)

        then: "the parser is blocked on the full buffer"
        !loader.sitemapFullyLoaded
        loader.checkReadiness() instanceof Readiness.Ready
        loader.getPendingCount() <= 2

        when:
        Request r = loader.fetchNextRequest().get()

        then:
        loader.checkReadiness() instanceof Readiness.Ready

        when:
        List<String> rest = drain(loader)
        loader.markRequestAsHandled(r)

        then:
        rest.size() == 11
        loader.checkReadiness() instanceof Readiness.Finished

        cleanup:
        loader.teardown()
    }

    def "marking an unknown request as handled throws"() {
        given:
        SitemapRequestLoader loader = SitemapRequestLoader.open(options().build(), scope)

        when:
        loader.markRequestAsHandled(Request.of("https://nope.example/"))

        then:
        thrown(IllegalStateException)

        cleanup:
        loader.teardown()
    }

    def "state is persisted with in-progress URLs at the front and restored by a new loader"() {
        given:
        KeyValueStore kvs = KeyValueStore.open(scope, StorageIdentifier.defaultStorage())
        SitemapRequestLoader loader = SitemapRequestLoader.open(options().persistenceEnabled(true).persistStateKey("SM_STATE").build(), scope)
        Request first = loader.fetchNextRequest().get()
        Request second = loader.fetchNextRequest().get()
        first.userData().marker = "kept"

        when:
        waitUntil { loader.sitemapFullyLoaded }
        loader.persistState()
        Map record = (Map) kvs.getValue("SM_STATE").get()

        then:
        record.urlQueue.take(2) == [first.url(), second.url()]
        record.urlQueue.size() == 12
        record.sitemapParsingProgress.processedSitemapUrls.size() == 3
        record.sitemapParsingProgress.pendingSitemapUrls == []
        record.requestData.size() == 2
        record.abortLoading == false
        record.closed == false

        when:
        loader.teardown()
        Map afterTeardown = (Map) kvs.getValue("SM_STATE").get()

        then:
        afterTeardown.closed == true

        when: "a fresh loader restores from a non-closed record: in-progress first, user data kept, no re-parsing"
        afterTeardown.closed = false
        afterTeardown.abortLoading = false
        kvs.setValue("SM_STATE", afterTeardown)
        int hitsBefore = hits.get()
        SitemapRequestLoader restored = SitemapRequestLoader.open(options().persistenceEnabled(true).persistStateKey("SM_STATE").build(), scope)
        Request r1 = restored.fetchNextRequest().get()

        then:
        r1.url() == first.url()
        r1.userData().marker == "kept"
        restored.fetchNextRequest().get().url() == second.url()
        drain(restored).size() == 10
        hits.get() == hitsBefore   // every sitemap was already processed

        cleanup:
        restored.teardown()
    }

    def "the legacy single-sitemap record format is understood and interrupted sitemaps are re-parsed"() {
        given:
        KeyValueStore kvs = KeyValueStore.open(scope, StorageIdentifier.defaultStorage())
        kvs.setValue("SM_LEGACY", [
                sitemapParsingProgress: [
                        pendingSitemapUrls  : [],
                        inProgressSitemapUrl: "${base}/a.xml".toString(),
                        inProgressEntries   : ["${base}/a/1".toString(), "${base}/a/2".toString()],
                ],
                urlQueue              : [],
                requestData           : [],
                abortLoading          : false,
                closed                : false,
        ])

        when:
        SitemapRequestLoader loader = SitemapRequestLoader.open(SitemapRequestLoader.Options.builder([])
                .persistenceEnabled(true).persistStateKey("SM_LEGACY").build(), scope)
        List<String> urls = drain(loader)

        then: "a.xml is re-parsed, skipping the two URLs already emitted"
        urls.toSet() == ((3..5).collect { "${base}/a/${it}".toString() } + ["${base}/shared".toString()]).toSet()

        cleanup:
        loader.teardown()
    }

    def "a timeout aborts loading; what was buffered is still served, then the loader finishes"() {
        given:
        delayMillis = 400
        SitemapRequestLoader loader = SitemapRequestLoader.open(options().timeout(Duration.ofMillis(600)).build(), scope)

        when:
        List<String> urls = drain(loader)

        then:
        loader.loadingAborted
        urls.size() < 12
        loader.checkReadiness() instanceof Readiness.Finished

        cleanup:
        loader.teardown()
    }

    private static void waitUntil(Closure<Boolean> c) {
        long deadline = System.currentTimeMillis() + 10000
        while (!c.call()) {
            if (System.currentTimeMillis() > deadline) throw new AssertionError("timed out")
            Thread.sleep(20)
        }
    }
}
