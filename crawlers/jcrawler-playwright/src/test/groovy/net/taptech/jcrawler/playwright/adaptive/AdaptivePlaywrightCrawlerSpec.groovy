package net.taptech.jcrawler.playwright.adaptive

import com.sun.net.httpserver.HttpServer
import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.core.CrawlerScope
import net.taptech.jcrawler.request.Request
import net.taptech.jcrawler.storage.Dataset
import net.taptech.jcrawler.storage.KeyValueStore
import net.taptech.jcrawler.storage.StorageIdentifier
import spock.lang.Requires
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.Timeout

import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** Ported from test/core/crawlers/adaptive-playwright-crawler.test.ts (core detection and attempt-isolation cases). */
@Requires({ System.getProperty('jcrawler.browserTests') == 'true' })
@Timeout(300)
class AdaptivePlaywrightCrawlerSpec extends Specification {

    @Shared HttpServer server
    @Shared String url

    CrawlerScope scope = CrawlerScope.builder().name("adaptive-spec")
            .configuration(Configuration.builder().persistStorage(false).persistStateInterval(Duration.ofHours(1)).build()).build()

    def setupSpec() {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
        Map<String, String> pages = [
                "/static" : "<html><head><title>Static</title></head><body><h1>Static heading</h1><a href='/static2'>next</a></body></html>",
                "/static2": "<html><head><title>Static 2</title></head><body><h1>Second heading</h1></body></html>",
                "/dynamic": "<html><head><title>Dynamic</title></head><body><div id='root'></div><script>document.getElementById('root').innerHTML = '<h1>Rendered heading</h1>';</script></body></html>",
        ]
        server.createContext("/") { ex ->
            String body = pages[ex.requestURI.path] ?: "<html><body>missing</body></html>"
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            ex.sendResponseHeaders(pages.containsKey(ex.requestURI.path) ? 200 : 404, bytes.length)
            ex.responseBody.withStream { it.write(bytes) }
        }
        server.start()
        url = "http://127.0.0.1:${server.address.port}"
    }

    def cleanupSpec() { server?.stop(0) }

    def cleanup() { scope.close() }

    /** A predictor with scripted predictions that records what gets stored. */
    static class ScriptedPredictor implements RenderingTypePredictorApi {
        Map<String, RenderingTypePrediction> predictions = [:]
        List stored = new CopyOnWriteArrayList<>()
        RenderingTypePrediction predict(Request r) { predictions[URI.create(r.url()).path] ?: new RenderingTypePrediction(RenderingType.CLIENT_ONLY, 0d) }
        void storeResult(List<Request> rs, RenderingType t) { rs.each { stored << [URI.create(it.url()).path, t] } }
    }

    AdaptivePlaywrightCrawlerOptions.Builder options(ScriptedPredictor predictor) {
        AdaptivePlaywrightCrawler.optionsBuilder().scope(scope).maxRequestRetries(0).statusMessageLoggingInterval(Duration.ofHours(1))
                .renderingTypePredictor(predictor).headless(true)
    }

    long stat(AdaptivePlaywrightCrawler c, String key) { ((Number) c.statistics().state().extension[key]).longValue() }

    def "static pages run over HTTP, client-only pages in the browser; both see the same selector API"() {
        given:
        def predictor = new ScriptedPredictor(predictions: [
                "/static" : new RenderingTypePrediction(RenderingType.STATIC, 0d),
                "/dynamic": new RenderingTypePrediction(RenderingType.CLIENT_ONLY, 0d)])
        def crawler = new AdaptivePlaywrightCrawler(options(predictor)
                .requestHandler({ ctx -> ctx.pushData([url: ctx.request().url(), h1: ctx.querySelectorOne("h1").text(), browser: ctx.isBrowserAttempt()]) })
                .build())

        when:
        def stats = crawler.run(["${url}/static".toString(), "${url}/dynamic".toString()])
        def items = Dataset.open(scope, StorageIdentifier.defaultStorage()).getData().items()

        then:
        stats.requestsSucceeded() == 2
        items.find { it.url.endsWith("/static") }.h1 == "Static heading"
        items.find { it.url.endsWith("/static") }.browser == false
        items.find { it.url.endsWith("/dynamic") }.h1 == "Rendered heading"
        items.find { it.url.endsWith("/dynamic") }.browser == true
        stat(crawler, AdaptivePlaywrightCrawler.HTTP_ONLY_RUNS) == 1
        stat(crawler, AdaptivePlaywrightCrawler.BROWSER_RUNS) == 1
        predictor.stored.isEmpty()

        cleanup:
        crawler.destroy()
    }

    def "a detection run compares both attempts and stores the rendering type; only the browser attempt's writes are kept"() {
        given:
        def predictor = new ScriptedPredictor(predictions: [
                "/static" : new RenderingTypePrediction(RenderingType.STATIC, 1d),
                "/dynamic": new RenderingTypePrediction(RenderingType.STATIC, 1d)])
        def crawler = new AdaptivePlaywrightCrawler(options(predictor)
                .requestHandler({ ctx -> ctx.pushData([h1: ctx.querySelectorOne("h1").text()]) })
                .build())

        when:
        crawler.run(["${url}/static".toString(), "${url}/dynamic".toString()])
        def items = Dataset.open(scope, StorageIdentifier.defaultStorage()).getData().items()

        then:
        items*.h1.toSet() == ["Static heading", "Rendered heading"].toSet()
        items.size() == 2
        predictor.stored.toSet() == [["/static", RenderingType.STATIC], ["/dynamic", RenderingType.CLIENT_ONLY]].toSet()
        stat(crawler, AdaptivePlaywrightCrawler.BROWSER_RUNS) == 2
        stat(crawler, AdaptivePlaywrightCrawler.HTTP_ONLY_RUNS) == 0
        crawler.inFlightRenderingTypeDetectionCount() == 0

        cleanup:
        crawler.destroy()
    }

    def "a rejected HTTP result retries in the browser, counts a misprediction and discards the HTTP writes and state changes"() {
        given:
        def predictor = new ScriptedPredictor(predictions: ["/static": new RenderingTypePrediction(RenderingType.STATIC, 0d)])
        List attempts = new CopyOnWriteArrayList<>()
        def crawler = new AdaptivePlaywrightCrawler(options(predictor)
                .resultChecker({ view, request -> view.datasetItems().any { it.browser == true } })
                .requestHandler({ ctx ->
                    Map state = ctx.useState({ -> [runs: 0L] as Map<String, Object> })
                    state.runs = ((Number) state.runs).longValue() + 1
                    attempts << ctx.isBrowserAttempt()
                    ctx.pushData([h1: ctx.querySelectorOne("h1").text(), browser: ctx.isBrowserAttempt()])
                })
                .build())

        when:
        def stats = crawler.run(["${url}/static".toString()])
        def items = Dataset.open(scope, StorageIdentifier.defaultStorage()).getData().items()

        then:
        stats.requestsSucceeded() == 1
        attempts == [false, true]
        items.size() == 1
        items[0].browser == true
        stat(crawler, AdaptivePlaywrightCrawler.MISPREDICTIONS) == 1
        predictor.stored == [["/static", RenderingType.CLIENT_ONLY]]
        KeyValueStore.open(scope, StorageIdentifier.defaultStorage()).getValue("CRAWLEE_STATE_" + crawler.id()).get().runs == 1

        cleanup:
        crawler.destroy()
    }

    def "shouldPropagateError decides whether an HTTP failure falls back to the browser or fails the request"() {
        given:
        def predictor = new ScriptedPredictor(predictions: ["/static": new RenderingTypePrediction(RenderingType.STATIC, 0d)])
        List<String> failed = new CopyOnWriteArrayList<>()
        def propagating = new AdaptivePlaywrightCrawler(options(predictor).shouldPropagateError({ e, ctx -> true })
                .requestHandler({ ctx -> if (!ctx.isBrowserAttempt()) throw new IllegalStateException("http failed") })
                .failedRequestHandler({ ctx, e -> failed << e.message }).build())
        def fallingBack = new AdaptivePlaywrightCrawler(options(predictor)
                .requestHandler({ ctx -> if (!ctx.isBrowserAttempt()) throw new IllegalStateException("http failed"); ctx.pushData([ok: true]) }).build())

        when:
        def s1 = propagating.run(["${url}/static".toString()])
        def s2 = fallingBack.run(["${url}/static".toString()])

        then:
        s1.requestsFailed() == 1
        failed == ["http failed"]
        stat(propagating, AdaptivePlaywrightCrawler.BROWSER_RUNS) == 0
        s2.requestsSucceeded() == 1
        stat(fallingBack, AdaptivePlaywrightCrawler.BROWSER_RUNS) == 1
        Dataset.open(scope, StorageIdentifier.defaultStorage()).getData().items().size() == 1

        cleanup:
        propagating.destroy(); fallingBack.destroy()
    }

    def "enqueueLinks works from both attempt kinds"() {
        given:
        def predictor = new ScriptedPredictor(predictions: ["/static": new RenderingTypePrediction(RenderingType.STATIC, 0d),
                                                             "/static2": new RenderingTypePrediction(RenderingType.CLIENT_ONLY, 0d)])
        List<String> seen = new CopyOnWriteArrayList<>()
        def crawler = new AdaptivePlaywrightCrawler(options(predictor)
                .requestHandler({ ctx -> seen << ctx.request().url(); ctx.enqueueLinks() }).build())

        when:
        crawler.run(["${url}/static".toString()])

        then:
        seen.toSet() == ["${url}/static".toString(), "${url}/static2".toString()].toSet()

        cleanup:
        crawler.destroy()
    }
}
