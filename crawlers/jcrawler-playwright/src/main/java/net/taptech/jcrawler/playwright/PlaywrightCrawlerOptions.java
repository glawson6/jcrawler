package net.taptech.jcrawler.playwright;

import com.microsoft.playwright.Page;
import com.microsoft.playwright.Response;
import net.taptech.jcrawler.basic.crawler.BasicCrawlerOptions;
import net.taptech.jcrawler.basic.crawler.CrawlingContext;
import net.taptech.jcrawler.basic.crawler.ErrorHandler;
import net.taptech.jcrawler.basic.crawler.RequestHandler;
import net.taptech.jcrawler.basic.crawler.RobotsTxtPolicy;
import net.taptech.jcrawler.basic.crawler.SkippedRequestCallback;
import net.taptech.jcrawler.basic.pipeline.ContextMiddleware;
import net.taptech.jcrawler.basic.session.SessionPool;
import net.taptech.jcrawler.browser.BrowserCrawlerOptions;
import net.taptech.jcrawler.browser.BrowserHook;
import net.taptech.jcrawler.browser.pool.BrowserPool;
import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.proxy.ProxyConfiguration;
import net.taptech.jcrawler.request.RequestLoader;
import net.taptech.jcrawler.request.RequestManager;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Options of {@link PlaywrightCrawler}: the browser crawler options plus how browsers are launched.
 *
 * <p>Ported from packages/playwright-crawler/src/internals/playwright-crawler.ts ({@code PlaywrightCrawlerOptions}).
 */
public record PlaywrightCrawlerOptions(
        BrowserCrawlerOptions<Page, Response, PlaywrightCrawlingContext> browser,
        PlaywrightLaunchOptions launchContext,
        boolean launchContextConfigured,
        Optional<PlaywrightRemoteBrowserOptions> remoteBrowser) {

    public PlaywrightCrawlerOptions {
        if (browser == null) throw new IllegalArgumentException("browser options are required");
        launchContext = launchContext == null ? PlaywrightLaunchOptions.defaults() : launchContext;
        if (launchContext.proxyUrl().isPresent()) {
            throw new IllegalArgumentException("PlaywrightCrawlerOptions.launchContext.proxyUrl is not allowed in PlaywrightCrawler. Use PlaywrightCrawlerOptions.proxyConfiguration");
        }
        if (browser.browserPool().isPresent() && launchContextConfigured) {
            throw new IllegalArgumentException("launchContext cannot be combined with an injected browserPool; configure the pool's plugin instead.");
        }
        remoteBrowser = remoteBrowser == null ? Optional.empty() : remoteBrowser;
        if (remoteBrowser.isPresent() && (launchContextConfigured || browser.headless().isPresent() || browser.browserPool().isPresent())) {
            throw new IllegalArgumentException("remoteBrowser cannot be combined with launchContext, headless or an injected browserPool: the remote browser is already running.");
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private final BrowserCrawlerOptions.Builder<Page, Response, PlaywrightCrawlingContext> browser = BrowserCrawlerOptions.builder();
        private PlaywrightLaunchOptions launchContext;
        private PlaywrightRemoteBrowserOptions remoteBrowser;

        /** The underlying browser-crawler options builder, for anything without a shortcut here. */
        public BrowserCrawlerOptions.Builder<Page, Response, PlaywrightCrawlingContext> browser() { return browser; }
        public Builder browser(Consumer<BrowserCrawlerOptions.Builder<Page, Response, PlaywrightCrawlingContext>> configure) { configure.accept(browser); return this; }
        public BasicCrawlerOptions.Builder<PlaywrightCrawlingContext> basic() { return browser.basic(); }

        public Builder launchContext(PlaywrightLaunchOptions v) { launchContext = v; return this; }
        /** Attach to a running browser (Playwright server or CDP endpoint) instead of launching one. */
        public Builder remoteBrowser(PlaywrightRemoteBrowserOptions v) { remoteBrowser = v; return this; }
        public Builder headless(Boolean v) { browser.headless(v); return this; }
        public Builder navigationTimeout(Duration v) { browser.navigationTimeout(v); return this; }
        public Builder navigationTimeoutSecs(long secs) { browser.navigationTimeoutSecs(secs); return this; }
        public Builder preNavigationHook(BrowserHook<? super PlaywrightCrawlingContext> v) { browser.preNavigationHook(v); return this; }
        public Builder postNavigationHook(BrowserHook<? super PlaywrightCrawlingContext> v) { browser.postNavigationHook(v); return this; }
        public Builder browserPool(BrowserPool<Page> v) { browser.browserPool(v); return this; }
        public Builder saveResponseCookies(boolean v) { browser.saveResponseCookies(v); return this; }
        public Builder ignoreShadowRoots(boolean v) { browser.ignoreShadowRoots(v); return this; }
        public Builder ignoreIframes(boolean v) { browser.ignoreIframes(v); return this; }

        // --- shortcuts to the most used basic options ---
        public Builder requestHandler(RequestHandler<PlaywrightCrawlingContext> v) { browser.requestHandler(v); return this; }
        public Builder extendContext(ContextMiddleware<CrawlingContext, ? extends CrawlingContext> v) { browser.extendContext(v); return this; }
        public Builder errorHandler(ErrorHandler<PlaywrightCrawlingContext> v) { browser.errorHandler(v); return this; }
        public Builder failedRequestHandler(ErrorHandler<PlaywrightCrawlingContext> v) { browser.failedRequestHandler(v); return this; }
        public Builder requestList(RequestLoader v) { browser.requestList(v); return this; }
        public Builder requestManager(RequestManager v) { browser.requestManager(v); return this; }
        public Builder requestHandlerTimeout(Duration v) { browser.requestHandlerTimeout(v); return this; }
        public Builder requestHandlerTimeoutSecs(long secs) { browser.requestHandlerTimeoutSecs(secs); return this; }
        public Builder maxRequestRetries(int v) { browser.maxRequestRetries(v); return this; }
        public Builder maxRequestsPerCrawl(Long v) { browser.maxRequestsPerCrawl(v); return this; }
        public Builder maxCrawlDepth(Integer v) { browser.maxCrawlDepth(v); return this; }
        public Builder sameDomainDelay(Duration v) { browser.sameDomainDelay(v); return this; }
        public Builder minConcurrency(Integer v) { browser.minConcurrency(v); return this; }
        public Builder maxConcurrency(Integer v) { browser.maxConcurrency(v); return this; }
        public Builder initialConcurrency(Integer v) { browser.initialConcurrency(v); return this; }
        public Builder maxRequestsPerMinute(Integer v) { browser.maxRequestsPerMinute(v); return this; }
        public Builder keepAlive(boolean v) { browser.keepAlive(v); return this; }
        public Builder sessionPool(SessionPool v) { browser.sessionPool(v); return this; }
        public Builder proxyConfiguration(ProxyConfiguration v) { browser.proxyConfiguration(v); return this; }
        public Builder blockedStatusCodes(Set<Integer> v) { browser.blockedStatusCodes(v); return this; }
        public Builder retryOnBlocked(boolean v) { browser.retryOnBlocked(v); return this; }
        public Builder respectRobotsTxtFile(boolean v) { browser.respectRobotsTxtFile(v); return this; }
        public Builder respectRobotsTxtFile(RobotsTxtPolicy v) { browser.respectRobotsTxtFile(v); return this; }
        public Builder onSkippedRequest(SkippedRequestCallback v) { browser.onSkippedRequest(v); return this; }
        public Builder scope(CrawlerScope v) { browser.scope(v); return this; }
        public Builder id(String v) { browser.id(v); return this; }
        public Builder ignoreHttpErrorStatusCodes(Set<Integer> v) { browser.ignoreHttpErrorStatusCodes(v); return this; }
        public Builder additionalHttpErrorStatusCodes(Set<Integer> v) { browser.additionalHttpErrorStatusCodes(v); return this; }
        public Builder statusMessageLoggingInterval(Duration v) { browser.statusMessageLoggingInterval(v); return this; }

        public PlaywrightCrawlerOptions build() {
            return new PlaywrightCrawlerOptions(browser.build(), launchContext, launchContext != null, Optional.ofNullable(remoteBrowser));
        }
    }
}
