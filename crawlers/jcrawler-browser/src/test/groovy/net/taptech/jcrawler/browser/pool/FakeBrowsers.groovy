package net.taptech.jcrawler.browser.pool

import net.taptech.jcrawler.http.cookies.BrowserCookie
import net.taptech.jcrawler.utils.url.Urls

import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.regex.Matcher

/** An in-memory "browser" library used to test the pool and crawler without Playwright. */
class FakeBrowsers {

    static class FakeBrowser {
        final String id
        final Map<String, Object> launchOptions
        final List<FakePage> pages = new CopyOnWriteArrayList<>()
        volatile boolean closed
        FakeBrowser(String id, Map<String, Object> launchOptions) { this.id = id; this.launchOptions = launchOptions }
    }

    static class FakePage {
        final FakeBrowser browser
        final Map<String, Object> options
        volatile String url = "about:blank"
        volatile String html = ""
        volatile boolean closed
        volatile Duration defaultTimeout
        volatile boolean fingerprintInjected
        final List<BrowserCookie> cookies = new CopyOnWriteArrayList<>()
        FakePage(FakeBrowser browser, Map<String, Object> options) { this.browser = browser; this.options = options }
    }

    static class FakeResponse {
        final int status
        final Map<String, String> headers
        FakeResponse(int status, Map<String, String> headers = [:]) { this.status = status; this.headers = headers }
    }

    static class FakePageOps implements PageOps<FakePage, FakeResponse> {
        String url(FakePage page) { page.url }
        void stopLoading(FakePage page) {}
        void close(FakePage page) { page.closed = true }
        void setDefaultTimeout(FakePage page, Duration timeout) { page.defaultTimeout = timeout }
        List<String> foundSelectors(FakePage page, List<String> selectors) {
            selectors.findAll { sel -> page.html.contains("<!--selector:${sel}-->".toString()) }
        }
        List<String> extractLinks(FakePage page, String selector, String baseUrl) {
            List<String> out = []
            Matcher m = (page.html =~ /href="([^"]+)"/)
            while (m.find()) { Urls.tryAbsoluteUrl(m.group(1), baseUrl).ifPresent { out << it } }
            out
        }
        int status(FakeResponse r) { r.status }
        Optional<String> header(FakeResponse r, String name) { Optional.ofNullable(r.headers[name]) }
        boolean isNavigationTimeout(Throwable e) { e.message?.contains("Timeout") }
    }

    static class FakePlugin implements BrowserPlugin<FakeBrowser, FakePage, Map<String, Object>, Map<String, Object>> {
        final AtomicInteger launches = new AtomicInteger()
        final List<FakeBrowser> browsers = new CopyOnWriteArrayList<>()
        final boolean incognito
        final FakePageOps ops = new FakePageOps()
        volatile Closure<?> onLaunch
        FakePlugin(boolean incognito = false) { this.incognito = incognito }

        String name() { "FakePlugin" }
        String browserName() { "chromium" }
        Optional<String> proxyUrl() { Optional.empty() }
        boolean useIncognitoPages() { incognito }
        Optional<Path> userDataDir() { Optional.empty() }
        boolean browserPerProxy() { false }
        boolean ignoreProxyCertificate() { false }
        LaunchContext<Map<String, Object>> createLaunchContext(String id, Optional<String> proxyUrl, Optional<Map<String, Object>> launchOptions) {
            new LaunchContext<Map<String, Object>>(id, this, new LinkedHashMap<>(launchOptions.orElse([:])), proxyUrl, incognito, Optional.empty(), false, false, false)
        }
        BrowserController<FakeBrowser, FakePage, Map<String, Object>, Map<String, Object>> createController() { new FakeController(this) }
        FakeBrowser launch(LaunchContext<Map<String, Object>> context, BrowserWorker worker) {
            assert worker.isWorkerThread()
            onLaunch?.call(context)
            FakeBrowser b = new FakeBrowser("b" + launches.incrementAndGet(), context.launchOptions())
            browsers << b
            b
        }
        boolean isChromiumBased(LaunchContext<Map<String, Object>> context) { true }
        void applyFingerprintToLaunchOptions(LaunchContext<Map<String, Object>> context, Fingerprint fp) {
            context.launchOptions().userAgent = fp.userAgent(); context.launchOptions().viewport = [fp.viewportWidth(), fp.viewportHeight()]
        }
        Map<String, Object> applyFingerprintToPageOptions(Map<String, Object> pageOptions, Fingerprint fp) {
            pageOptions.putIfAbsent("userAgent", fp.userAgent()); pageOptions
        }
        Map<String, Object> newPageOptions(Optional<String> proxyUrl, boolean ignoreTlsErrors, Optional<Map<String, Object>> userOptions) {
            Map<String, Object> o = new LinkedHashMap<>(userOptions.orElse([:]))
            proxyUrl.ifPresent { o.proxy = it }
            if (ignoreTlsErrors) o.ignoreHTTPSErrors = true
            o
        }
        PageOps<FakePage, ?> pageOps() { ops }
    }

    static class FakeController extends BrowserController<FakeBrowser, FakePage, Map<String, Object>, Map<String, Object>> {
        FakeController(FakePlugin plugin) { super(plugin) }
        void injectFingerprint(FakePage page, Fingerprint fp) { assert worker().isWorkerThread(); page.fingerprintInjected = true }
        protected FakePage doNewPage(Optional<Map<String, Object>> pageOptions) {
            assert worker().isWorkerThread()
            FakePage p = new FakePage(browser(), pageOptions.orElse([:])); browser().pages << p; p
        }
        protected void doClose() { assert worker().isWorkerThread(); browser().closed = true }
        protected void doKill() { browser().closed = true }
        protected List<BrowserCookie> doGetCookies(FakePage page) { new ArrayList<>(page.cookies) }
        protected void doSetCookies(FakePage page, List<BrowserCookie> cookies) { page.cookies.addAll(cookies) }
    }
}
