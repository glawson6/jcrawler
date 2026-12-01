package net.taptech.jcrawler.playwright.utils

import com.microsoft.playwright.Browser
import com.microsoft.playwright.BrowserType
import com.microsoft.playwright.Page
import com.microsoft.playwright.Playwright
import com.sun.net.httpserver.HttpServer
import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.core.CrawlerScope
import net.taptech.jcrawler.request.Request
import net.taptech.jcrawler.request.RequestOptions
import net.taptech.jcrawler.request.RequestQueue
import net.taptech.jcrawler.storage.KeyValueStore
import net.taptech.jcrawler.storage.StorageIdentifier
import net.taptech.jcrawler.utils.glob.UrlPattern
import spock.lang.Requires
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.Timeout

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

/**
 * Browser-backed tests of the page utilities (run with {@code -Pbrowser-tests}). Ported in spirit from
 * test/core/crawlers/playwright-crawler.test.ts and test/core/playwright_utils.test.ts.
 */
@Requires({ System.getProperty('jcrawler.browserTests') == 'true' })
@Timeout(180)
class PlaywrightUtilsSpec extends Specification {

    @Shared HttpServer server
    @Shared String base
    @Shared Playwright playwright
    @Shared Browser browser
    @Shared AtomicInteger cssHits = new AtomicInteger()
    @Shared List<String> echoed = [].asSynchronized()
    @Shared CrawlerScope scope

    def setupSpec() {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
        base = "http://127.0.0.1:${server.address.port}"
        serve("/plain", "text/html", '<html><head><link rel="stylesheet" href="/style.css"></head><body><h1 id="h">Plain</h1><a href="/one">one</a></body></html>')
        server.createContext("/style.css") { ex -> cssHits.incrementAndGet(); reply(ex, 200, "text/css", "body{color:red}") }
        serve("/shadow", "text/html", '''<html><body><div id="host"></div><iframe id="f" src="/framed"></iframe>
            <script>const r = document.getElementById('host').attachShadow({mode:'open'}); r.innerHTML = '<p class="in-shadow">shadow text</p>';</script></body></html>''')
        serve("/framed", "text/html", '<html><body><p class="framed">framed text</p></body></html>')
        serve("/scroll", "text/html", '''<html><body><div id="list"></div>
            <script>let n = 0; function add(){ for (let i=0;i<20;i++){ const d=document.createElement('div'); d.className='item'; d.style.height='100px'; d.textContent='item ' + (n++); document.getElementById('list').appendChild(d);} }
            add(); window.addEventListener('scroll', () => { if (n < 100 && window.innerHeight + window.scrollY >= document.body.scrollHeight - 50) { fetch('/more').then(() => add()); } });</script></body></html>''')
        serve("/more", "application/json", "{}")
        server.createContext("/echo") { ex ->
            String body = new String(ex.requestBody.readAllBytes(), StandardCharsets.UTF_8)
            echoed << ex.requestMethod + ":" + body + ":" + (ex.requestHeaders.getFirst("X-Test") ?: "")
            reply(ex, 200, "text/html", "<html><body>echo ${ex.requestMethod} ${body}</body></html>".toString())
        }
        serve("/click", "text/html", '''<html><body>
            <button id="open" onclick="window.open('/popup-target')">open</button>
            <button id="push" onclick="history.pushState({}, '', '/pushed-state')">push</button>
            <a id="link" href="/clicked-link">link</a>
            <button id="loc" onclick="location.href='/navigated'">nav</button>
            <button id="ext" onclick="location.href='https://other.example/x'">ext</button>
            </body></html>''')
        serve("/popup-target", "text/html", "<html><body>popup</body></html>")
        serve("/navigated", "text/html", "<html><body>navigated</body></html>")
        serve("/clicked-link", "text/html", "<html><body>clicked</body></html>")
        server.start()
        playwright = Playwright.create()
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true))
        scope = CrawlerScope.builder().name("pw-utils-spec")
                .configuration(Configuration.builder().persistStorage(false).persistStateInterval(Duration.ofHours(1)).build()).build()
    }

    def cleanupSpec() {
        browser?.close(); playwright?.close(); server?.stop(0); scope?.close()
    }

    private void serve(String path, String type, String body) {
        server.createContext(path) { ex -> reply(ex, 200, type, body) }
    }

    private static void reply(com.sun.net.httpserver.HttpExchange ex, int status, String type, String body) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8)
        ex.responseHeaders.add("Content-Type", type + "; charset=utf-8")
        ex.sendResponseHeaders(status, bytes.length)
        ex.responseBody.withStream { it.write(bytes) }
    }

    Page newPage() { browser.newPage() }

    def "injectJQuery makes \$ available and survives navigations"() {
        given:
        Page page = newPage()
        page.navigate("${base}/plain")

        when:
        PlaywrightUtils.injectJQuery(page, true)

        then:
        page.evaluate("() => typeof window.jQuery") == "function"
        page.evaluate("() => \$('#h').text()") == "Plain"

        when:
        page.navigate("${base}/plain")

        then:
        page.evaluate("() => typeof window.jQuery") == "function"

        cleanup:
        page.close()
    }

    def "injectFile evaluates a script file in the page"() {
        given:
        Path file = Files.createTempFile("inject", ".js")
        Files.writeString(file, "window.__injected = 42;")
        Page page = newPage()
        page.navigate("${base}/plain")

        when:
        PlaywrightUtils.injectFile(page, file, InjectFileOptions.defaults())

        then:
        page.evaluate("() => window.__injected") == 42

        cleanup:
        page.close(); Files.deleteIfExists(file)
    }

    def "blockRequests blocks the CSS request"() {
        given:
        Page page = newPage()
        int before = cssHits.get()

        when:
        PlaywrightUtils.blockRequests(page, BlockRequestsOptions.defaults())
        page.navigate("${base}/plain")
        page.waitForTimeout(300)

        then:
        cssHits.get() == before

        when:
        Page unblocked = newPage()
        unblocked.navigate("${base}/plain")
        unblocked.waitForTimeout(300)

        then:
        cssHits.get() == before + 1

        cleanup:
        page.close(); unblocked.close()
    }

    def "parseWithJsoup sees shadow DOM text and iframe content, and honours the ignore flags"() {
        given:
        Page page = newPage()
        page.navigate("${base}/shadow")
        page.waitForTimeout(300)

        when:
        def full = PlaywrightUtils.parseWithJsoup(page, false, false)

        then:
        full.select(".in-shadow").text() == "shadow text"
        full.select(".crawlee-iframe-replacement .framed").text() == "framed text"
        full.select("[data-crawlee-iframe-id]").isEmpty()

        when:
        def noShadow = PlaywrightUtils.parseWithJsoup(page, true, true)

        then:
        noShadow.select(".in-shadow").isEmpty()
        noShadow.select("iframe#f").size() == 1
        noShadow.select(".crawlee-iframe-replacement").isEmpty()

        cleanup:
        page.close()
    }

    def "infiniteScroll loads content appended on scroll"() {
        given:
        Page page = newPage()
        page.navigate("${base}/scroll")

        when:
        PlaywrightUtils.infiniteScroll(page, InfiniteScrollOptions.builder().waitFor(Duration.ofSeconds(1)).timeout(Duration.ofSeconds(20)).build())

        then:
        (page.evaluate("() => document.querySelectorAll('.item').length") as int) > 20

        cleanup:
        page.close()
    }

    def "saveSnapshot writes a screenshot and the html to the key-value store"() {
        given:
        Page page = newPage()
        page.navigate("${base}/plain")

        when:
        def result = PlaywrightUtils.saveSnapshot(page, SaveSnapshotOptions.key("SNAP"), scope)
        def store = KeyValueStore.open(scope, StorageIdentifier.defaultStorage())

        then:
        result.screenshotKey().get() == "SNAP.jpg"
        result.htmlKey().get() == "SNAP.html"
        store.getRecord("SNAP.jpg").get().contentType().get().startsWith("image/jpeg")
        (store.getValue("SNAP.html").get() as String).contains("Plain")

        cleanup:
        page.close()
    }

    def "gotoExtended POSTs the payload with headers, and sets headers for GET"() {
        given:
        Page page = newPage()
        Request post = Request.of(RequestOptions.builder("${base}/echo").method("POST").payload("hello=1").header("X-Test", "yes").build())
        Request get = Request.of(RequestOptions.builder("${base}/echo").header("X-Test", "get").build())

        when:
        def response = PlaywrightUtils.gotoExtended(page, post, new Page.NavigateOptions().setTimeout(10000))

        then:
        response.get().status() == 200
        page.content().contains("echo POST hello=1")
        echoed.contains("POST:hello=1:yes")

        when:
        PlaywrightUtils.gotoExtended(page, get, new Page.NavigateOptions().setTimeout(10000))

        then:
        echoed.contains("GET::get")

        cleanup:
        page.close()
    }

    def "enqueueLinksByClickingElements captures popups, pushState and navigations without leaving the page"() {
        given:
        Page page = newPage()
        page.navigate("${base}/click")
        RequestQueue queue = RequestQueue.open(scope, StorageIdentifier.name("clicks"))

        when:
        def result = PlaywrightUtils.enqueueLinksByClickingElements(page, queue, ClickElementsOptions.builder("button, a#link")
                .excludeGlobs("https://other.example/**").label("CLICKED").waitForPageIdle(Duration.ofMillis(500)).build())
        List<String> urls = []
        Optional<Request> next
        while ((next = queue.fetchNextRequest()).isPresent()) { urls << next.get().url(); queue.markRequestAsHandled(next.get()) }

        then:
        result.addedRequests().size() >= 3
        urls.toSet().containsAll(["${base}/popup-target", "${base}/pushed-state", "${base}/navigated", "${base}/clicked-link"]*.toString())
        !urls.any { it.contains("other.example") }
        page.url() == "${base}/click".toString()

        cleanup:
        page.close()
    }

    def "handleCloudflareChallenge returns empty on a page without a challenge"() {
        given:
        Page page = newPage()
        def response = page.navigate("${base}/plain")

        expect:
        PlaywrightUtils.handleCloudflareChallenge(page, "${base}/plain", CloudflareChallengeOptions.defaults(), Optional.of(response)).isEmpty()

        cleanup:
        page.close()
    }
}
