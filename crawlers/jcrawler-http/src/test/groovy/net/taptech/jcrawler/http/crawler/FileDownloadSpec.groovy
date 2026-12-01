package net.taptech.jcrawler.http.crawler

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.core.WireMockConfiguration
import net.taptech.jcrawler.basic.crawler.BasicCrawlerOptions
import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.core.CrawlerScope
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

import static com.github.tomakehurst.wiremock.client.WireMock.*

/** Ported from test/core/crawlers/file-download.test.ts. */
@Timeout(60)
class FileDownloadSpec extends Specification {

    @Shared
    WireMockServer server = new WireMockServer(WireMockConfiguration.options().dynamicPort().gzipDisabled(true))
    @Shared
    String url
    @Shared
    byte[] payload = new byte[64 * 1024]

    CrawlerScope scope

    def setupSpec() {
        new Random(1).nextBytes(payload)
        server.start()
        url = "http://127.0.0.1:${server.port()}"
        server.stubFor(get(urlEqualTo("/file.bin")).willReturn(ok().withHeader("content-type", "application/octet-stream").withBody(payload)))
        server.stubFor(get(urlEqualTo("/moved")).willReturn(aResponse().withStatus(302).withHeader("location", "/file.bin")))
    }

    def cleanupSpec() {
        server.stop()
    }

    def setup() {
        scope = CrawlerScope.builder().name("download-spec")
                .configuration(Configuration.builder().persistStorage(false).persistStateInterval(Duration.ofHours(1)).build()).build()
    }

    def cleanup() {
        scope.close()
    }

    BasicCrawlerOptions.Builder<FileDownloadCrawlingContext> options() {
        BasicCrawlerOptions.<FileDownloadCrawlingContext> builder().scope(scope).maxRequestRetries(0).statusMessageLoggingInterval(Duration.ofHours(1))
    }

    def "the handler reads the bytes synchronously"() {
        given:
        List<byte[]> seen = new CopyOnWriteArrayList<>()
        def crawler = new FileDownload(options().requestHandler({ ctx -> seen << ctx.response().bytes() }).build())

        when:
        def stats = crawler.run(["${url}/file.bin".toString()])

        then:
        stats.requestsSucceeded() == 1
        seen.size() == 1
        seen[0] == payload
    }

    def "the handler streams the body and receives the response and content type; redirects rewrite the url"() {
        given:
        List seen = new CopyOnWriteArrayList<>()
        def crawler = new FileDownload(options().requestHandler({ ctx ->
            byte[] all = ctx.stream().readAllBytes()
            seen << [all.length, ctx.response().status(), ctx.contentType().type(), ctx.request().url()]
        }).build())

        when:
        crawler.run(["${url}/moved".toString()])

        then:
        seen[0] == [payload.length, 200, "application/octet-stream", "${url}/file.bin".toString()]
    }

    def "a failed request stops its download"() {
        given:
        List failed = new CopyOnWriteArrayList<>()
        def crawler = new FileDownload(options().requestHandler({ ctx -> throw new IllegalStateException("nope") })
                .failedRequestHandler({ ctx, e -> failed << e.message }).build())

        when:
        crawler.run(["${url}/file.bin".toString()])

        then:
        failed == ["nope"]
    }
}
