package net.taptech.jcrawler.browser;

import net.taptech.jcrawler.basic.crawler.BasicCrawlerOptions;
import net.taptech.jcrawler.basic.crawler.CrawlingContext;
import net.taptech.jcrawler.basic.crawler.ErrorHandler;
import net.taptech.jcrawler.basic.crawler.RequestHandler;
import net.taptech.jcrawler.basic.crawler.RobotsTxtPolicy;
import net.taptech.jcrawler.basic.crawler.SkippedRequestCallback;
import net.taptech.jcrawler.basic.pipeline.ContextMiddleware;
import net.taptech.jcrawler.basic.session.SessionPool;
import net.taptech.jcrawler.browser.pool.BrowserPool;
import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.http.HttpClient;
import net.taptech.jcrawler.proxy.ProxyConfiguration;
import net.taptech.jcrawler.request.RequestLoader;
import net.taptech.jcrawler.request.RequestManager;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Options of {@link BrowserCrawler}: the {@link BasicCrawlerOptions} plus navigation and pool settings.
 *
 * <p>Ported from packages/browser-crawler/src/internals/browser-crawler.ts ({@code BrowserCrawlerOptions}).
 */
public record BrowserCrawlerOptions<P, R, C extends BrowserCrawlingContext<P, R>>(
        BasicCrawlerOptions<C> basic,
        Duration navigationTimeout,
        List<BrowserHook<? super C>> preNavigationHooks,
        List<BrowserHook<? super C>> postNavigationHooks,
        Optional<BrowserPool<P>> browserPool,
        boolean saveResponseCookies,
        boolean ignoreShadowRoots,
        boolean ignoreIframes,
        Optional<Boolean> headless) {

    public BrowserCrawlerOptions {
        if (basic == null) throw new IllegalArgumentException("basic options are required");
        if (navigationTimeout == null || !navigationTimeout.isPositive()) throw new IllegalArgumentException("navigationTimeout must be > 0");
        preNavigationHooks = preNavigationHooks == null ? List.of() : List.copyOf(preNavigationHooks);
        postNavigationHooks = postNavigationHooks == null ? List.of() : List.copyOf(postNavigationHooks);
        browserPool = browserPool == null ? Optional.empty() : browserPool;
        headless = headless == null ? Optional.empty() : headless;
        if (browserPool.isPresent() && headless.isPresent()) {
            throw new IllegalArgumentException("headless cannot be combined with an injected browserPool; configure the pool's plugin instead.");
        }
    }

    public static <P, R, C extends BrowserCrawlingContext<P, R>> Builder<P, R, C> builder() {
        return new Builder<>();
    }

    public static final class Builder<P, R, C extends BrowserCrawlingContext<P, R>> {
        private final BasicCrawlerOptions.Builder<C> basic = BasicCrawlerOptions.builder();
        private Duration navigationTimeout = Duration.ofSeconds(60);
        private final List<BrowserHook<? super C>> preNavigationHooks = new ArrayList<>();
        private final List<BrowserHook<? super C>> postNavigationHooks = new ArrayList<>();
        private BrowserPool<P> browserPool;
        private boolean saveResponseCookies = true;
        private boolean ignoreShadowRoots;
        private boolean ignoreIframes;
        private Boolean headless;

        public BasicCrawlerOptions.Builder<C> basic() { return basic; }
        public Builder<P, R, C> basic(Consumer<BasicCrawlerOptions.Builder<C>> configure) { configure.accept(basic); return this; }

        public Builder<P, R, C> navigationTimeout(Duration v) { navigationTimeout = v; return this; }
        public Builder<P, R, C> navigationTimeoutSecs(long secs) { navigationTimeout = Duration.ofSeconds(secs); return this; }
        public Builder<P, R, C> preNavigationHook(BrowserHook<? super C> v) { preNavigationHooks.add(v); return this; }
        public Builder<P, R, C> postNavigationHook(BrowserHook<? super C> v) { postNavigationHooks.add(v); return this; }
        public Builder<P, R, C> browserPool(BrowserPool<P> v) { browserPool = v; return this; }
        public Builder<P, R, C> saveResponseCookies(boolean v) { saveResponseCookies = v; return this; }
        public Builder<P, R, C> ignoreShadowRoots(boolean v) { ignoreShadowRoots = v; return this; }
        public Builder<P, R, C> ignoreIframes(boolean v) { ignoreIframes = v; return this; }
        public Builder<P, R, C> headless(Boolean v) { headless = v; return this; }

        // --- shortcuts to the most used basic options ---
        public Builder<P, R, C> requestHandler(RequestHandler<C> v) { basic.requestHandler(v); return this; }
        public Builder<P, R, C> extendContext(ContextMiddleware<CrawlingContext, ? extends CrawlingContext> v) { basic.extendContext(v); return this; }
        public Builder<P, R, C> errorHandler(ErrorHandler<C> v) { basic.errorHandler(v); return this; }
        public Builder<P, R, C> failedRequestHandler(ErrorHandler<C> v) { basic.failedRequestHandler(v); return this; }
        public Builder<P, R, C> requestList(RequestLoader v) { basic.requestList(v); return this; }
        public Builder<P, R, C> requestManager(RequestManager v) { basic.requestManager(v); return this; }
        public Builder<P, R, C> requestHandlerTimeout(Duration v) { basic.requestHandlerTimeout(v); return this; }
        public Builder<P, R, C> requestHandlerTimeoutSecs(long secs) { basic.requestHandlerTimeoutSecs(secs); return this; }
        public Builder<P, R, C> maxRequestRetries(int v) { basic.maxRequestRetries(v); return this; }
        public Builder<P, R, C> maxRequestsPerCrawl(Long v) { basic.maxRequestsPerCrawl(v); return this; }
        public Builder<P, R, C> maxCrawlDepth(Integer v) { basic.maxCrawlDepth(v); return this; }
        public Builder<P, R, C> sameDomainDelay(Duration v) { basic.sameDomainDelay(v); return this; }
        public Builder<P, R, C> minConcurrency(Integer v) { basic.minConcurrency(v); return this; }
        public Builder<P, R, C> maxConcurrency(Integer v) { basic.maxConcurrency(v); return this; }
        public Builder<P, R, C> initialConcurrency(Integer v) { basic.initialConcurrency(v); return this; }
        public Builder<P, R, C> maxRequestsPerMinute(Integer v) { basic.maxRequestsPerMinute(v); return this; }
        public Builder<P, R, C> keepAlive(boolean v) { basic.keepAlive(v); return this; }
        public Builder<P, R, C> sessionPool(SessionPool v) { basic.sessionPool(v); return this; }
        public Builder<P, R, C> proxyConfiguration(ProxyConfiguration v) { basic.proxyConfiguration(v); return this; }
        public Builder<P, R, C> blockedStatusCodes(Set<Integer> v) { basic.blockedStatusCodes(v); return this; }
        public Builder<P, R, C> retryOnBlocked(boolean v) { basic.retryOnBlocked(v); return this; }
        public Builder<P, R, C> respectRobotsTxtFile(boolean v) { basic.respectRobotsTxtFile(v); return this; }
        public Builder<P, R, C> respectRobotsTxtFile(RobotsTxtPolicy v) { basic.respectRobotsTxtFile(v); return this; }
        public Builder<P, R, C> onSkippedRequest(SkippedRequestCallback v) { basic.onSkippedRequest(v); return this; }
        public Builder<P, R, C> httpClient(HttpClient v) { basic.httpClient(v); return this; }
        public Builder<P, R, C> scope(CrawlerScope v) { basic.scope(v); return this; }
        public Builder<P, R, C> id(String v) { basic.id(v); return this; }
        public Builder<P, R, C> ignoreHttpErrorStatusCodes(Set<Integer> v) { basic.ignoreHttpErrorStatusCodes(v); return this; }
        public Builder<P, R, C> additionalHttpErrorStatusCodes(Set<Integer> v) { basic.additionalHttpErrorStatusCodes(v); return this; }
        public Builder<P, R, C> statusMessageLoggingInterval(Duration v) { basic.statusMessageLoggingInterval(v); return this; }

        public BrowserCrawlerOptions<P, R, C> build() {
            return new BrowserCrawlerOptions<>(basic.build(), navigationTimeout, preNavigationHooks, postNavigationHooks,
                    Optional.ofNullable(browserPool), saveResponseCookies, ignoreShadowRoots, ignoreIframes, Optional.ofNullable(headless));
        }
    }
}
