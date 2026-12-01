package net.taptech.jcrawler.playwright.adaptive;

import com.microsoft.playwright.Page;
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
import net.taptech.jcrawler.playwright.PlaywrightLaunchOptions;
import net.taptech.jcrawler.proxy.ProxyConfiguration;
import net.taptech.jcrawler.request.RequestLoader;
import net.taptech.jcrawler.request.RequestManager;
import net.taptech.jcrawler.storage.StorageWritePolicy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Consumer;

/**
 * Options of {@link AdaptivePlaywrightCrawler}. Transactional storage is always on (each attempt runs in its own
 * transaction); {@code attemptWritePolicy} defaults to deferring request-queue writes until commit.
 *
 * <p>Ported from adaptive-playwright-crawler.ts ({@code AdaptivePlaywrightCrawlerOptions}).
 */
public record AdaptivePlaywrightCrawlerOptions(
        BasicCrawlerOptions<AdaptivePlaywrightCrawlingContext> basic,
        Optional<Duration> navigationTimeout,
        List<AdaptiveHook> preNavigationHooks,
        List<AdaptiveHook> postNavigationHooks,
        double renderingTypeDetectionRatio,
        Optional<RenderingTypePredictorApi> renderingTypePredictor,
        Optional<ResultChecker> resultChecker,
        Optional<BiPredicate<Throwable, CrawlingContext>> shouldPropagateError,
        Optional<ResultComparator> resultComparator,
        PlaywrightLaunchOptions launchContext,
        Optional<Boolean> headless,
        Optional<BrowserPool<Page>> browserPool,
        StorageWritePolicy attemptWritePolicy) {

    public AdaptivePlaywrightCrawlerOptions {
        if (basic == null) throw new IllegalArgumentException("basic options are required");
        navigationTimeout = navigationTimeout == null ? Optional.empty() : navigationTimeout;
        preNavigationHooks = preNavigationHooks == null ? List.of() : List.copyOf(preNavigationHooks);
        postNavigationHooks = postNavigationHooks == null ? List.of() : List.copyOf(postNavigationHooks);
        if (renderingTypeDetectionRatio < 0 || renderingTypeDetectionRatio > 1) throw new IllegalArgumentException("renderingTypeDetectionRatio must be in [0, 1]");
        renderingTypePredictor = renderingTypePredictor == null ? Optional.empty() : renderingTypePredictor;
        resultChecker = resultChecker == null ? Optional.empty() : resultChecker;
        shouldPropagateError = shouldPropagateError == null ? Optional.empty() : shouldPropagateError;
        resultComparator = resultComparator == null ? Optional.empty() : resultComparator;
        launchContext = launchContext == null ? PlaywrightLaunchOptions.builder().build() : launchContext;
        if (launchContext.proxyUrl().isPresent()) {
            throw new IllegalArgumentException("launchContext.proxyUrl is not allowed in AdaptivePlaywrightCrawler. Use proxyConfiguration.");
        }
        headless = headless == null ? Optional.empty() : headless;
        browserPool = browserPool == null ? Optional.empty() : browserPool;
        attemptWritePolicy = attemptWritePolicy == null ? StorageWritePolicy.deferred() : attemptWritePolicy;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private final BasicCrawlerOptions.Builder<AdaptivePlaywrightCrawlingContext> basic = BasicCrawlerOptions.builder();
        private Duration navigationTimeout;
        private final List<AdaptiveHook> preNavigationHooks = new ArrayList<>();
        private final List<AdaptiveHook> postNavigationHooks = new ArrayList<>();
        private double renderingTypeDetectionRatio = 0.1;
        private RenderingTypePredictorApi renderingTypePredictor;
        private ResultChecker resultChecker;
        private BiPredicate<Throwable, CrawlingContext> shouldPropagateError;
        private ResultComparator resultComparator;
        private PlaywrightLaunchOptions launchContext;
        private Boolean headless;
        private BrowserPool<Page> browserPool;
        private StorageWritePolicy attemptWritePolicy = StorageWritePolicy.deferred();

        public BasicCrawlerOptions.Builder<AdaptivePlaywrightCrawlingContext> basic() { return basic; }
        public Builder basic(Consumer<BasicCrawlerOptions.Builder<AdaptivePlaywrightCrawlingContext>> c) { c.accept(basic); return this; }

        public Builder navigationTimeout(Duration v) { navigationTimeout = v; return this; }
        public Builder preNavigationHook(AdaptiveHook v) { preNavigationHooks.add(v); return this; }
        public Builder postNavigationHook(AdaptiveHook v) { postNavigationHooks.add(v); return this; }
        public Builder renderingTypeDetectionRatio(double v) { renderingTypeDetectionRatio = v; return this; }
        public Builder renderingTypePredictor(RenderingTypePredictorApi v) { renderingTypePredictor = v; return this; }
        public Builder resultChecker(ResultChecker v) { resultChecker = v; return this; }
        public Builder shouldPropagateError(BiPredicate<Throwable, CrawlingContext> v) { shouldPropagateError = v; return this; }
        public Builder resultComparator(ResultComparator v) { resultComparator = v; return this; }
        public Builder launchContext(PlaywrightLaunchOptions v) { launchContext = v; return this; }
        public Builder headless(Boolean v) { headless = v; return this; }
        public Builder browserPool(BrowserPool<Page> v) { browserPool = v; return this; }
        public Builder attemptWritePolicy(StorageWritePolicy v) { attemptWritePolicy = v; return this; }

        // --- shortcuts to the most used basic options ---
        public Builder requestHandler(RequestHandler<AdaptivePlaywrightCrawlingContext> v) { basic.requestHandler(v); return this; }
        public Builder extendContext(ContextMiddleware<CrawlingContext, ? extends CrawlingContext> v) { basic.extendContext(v); return this; }
        public Builder errorHandler(ErrorHandler<AdaptivePlaywrightCrawlingContext> v) { basic.errorHandler(v); return this; }
        public Builder failedRequestHandler(ErrorHandler<AdaptivePlaywrightCrawlingContext> v) { basic.failedRequestHandler(v); return this; }
        public Builder requestList(RequestLoader v) { basic.requestList(v); return this; }
        public Builder requestManager(RequestManager v) { basic.requestManager(v); return this; }
        public Builder requestHandlerTimeout(Duration v) { basic.requestHandlerTimeout(v); return this; }
        public Builder maxRequestRetries(int v) { basic.maxRequestRetries(v); return this; }
        public Builder maxRequestsPerCrawl(Long v) { basic.maxRequestsPerCrawl(v); return this; }
        public Builder maxCrawlDepth(Integer v) { basic.maxCrawlDepth(v); return this; }
        public Builder minConcurrency(Integer v) { basic.minConcurrency(v); return this; }
        public Builder maxConcurrency(Integer v) { basic.maxConcurrency(v); return this; }
        public Builder keepAlive(boolean v) { basic.keepAlive(v); return this; }
        public Builder sessionPool(SessionPool v) { basic.sessionPool(v); return this; }
        public Builder proxyConfiguration(ProxyConfiguration v) { basic.proxyConfiguration(v); return this; }
        public Builder blockedStatusCodes(Set<Integer> v) { basic.blockedStatusCodes(v); return this; }
        public Builder retryOnBlocked(boolean v) { basic.retryOnBlocked(v); return this; }
        public Builder respectRobotsTxtFile(boolean v) { basic.respectRobotsTxtFile(v); return this; }
        public Builder respectRobotsTxtFile(RobotsTxtPolicy v) { basic.respectRobotsTxtFile(v); return this; }
        public Builder onSkippedRequest(SkippedRequestCallback v) { basic.onSkippedRequest(v); return this; }
        public Builder httpClient(HttpClient v) { basic.httpClient(v); return this; }
        public Builder scope(CrawlerScope v) { basic.scope(v); return this; }
        public Builder id(String v) { basic.id(v); return this; }
        public Builder ignoreHttpErrorStatusCodes(Set<Integer> v) { basic.ignoreHttpErrorStatusCodes(v); return this; }
        public Builder additionalHttpErrorStatusCodes(Set<Integer> v) { basic.additionalHttpErrorStatusCodes(v); return this; }
        public Builder statusMessageLoggingInterval(Duration v) { basic.statusMessageLoggingInterval(v); return this; }

        public AdaptivePlaywrightCrawlerOptions build() {
            basic.transactionalStorage(false);   // attempts manage their own transactions
            return new AdaptivePlaywrightCrawlerOptions(basic.build(), Optional.ofNullable(navigationTimeout), preNavigationHooks, postNavigationHooks,
                    renderingTypeDetectionRatio, Optional.ofNullable(renderingTypePredictor), Optional.ofNullable(resultChecker),
                    Optional.ofNullable(shouldPropagateError), Optional.ofNullable(resultComparator), launchContext, Optional.ofNullable(headless),
                    Optional.ofNullable(browserPool), attemptWritePolicy);
        }
    }
}
