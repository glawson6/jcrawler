package net.taptech.jcrawler.basic.crawler;

import net.taptech.jcrawler.basic.autoscaling.ConcurrencyGovernor;
import net.taptech.jcrawler.basic.instrumentation.CrawlerInstrumentation;
import net.taptech.jcrawler.basic.pipeline.ContextMiddleware;
import net.taptech.jcrawler.basic.session.SessionPool;
import net.taptech.jcrawler.basic.statistics.CrawlerStatistics;
import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.core.TimeoutPolicy;
import net.taptech.jcrawler.http.HttpClient;
import net.taptech.jcrawler.proxy.ProxyConfiguration;
import net.taptech.jcrawler.request.RequestLoader;
import net.taptech.jcrawler.request.RequestManager;
import net.taptech.jcrawler.storage.KeyValueStore;
import net.taptech.jcrawler.storage.StorageWritePolicy;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;

/**
 * Options of {@link BasicCrawler}. Every option keeps Crawlee's name and default.
 *
 * <p>Ported from packages/basic-crawler/src/internals/basic-crawler.ts ({@code BasicCrawlerOptions}).
 */
public record BasicCrawlerOptions<C extends CrawlingContext>(
        Optional<RequestHandler<C>> requestHandler,
        Optional<ContextMiddleware<CrawlingContext, ? extends CrawlingContext>> extendContext,
        Optional<RequestLoader> requestList,
        Optional<RequestManager> requestManager,
        Duration requestHandlerTimeout,
        Optional<ErrorHandler<C>> errorHandler,
        Optional<ErrorHandler<C>> failedRequestHandler,
        int maxRequestRetries,
        Duration sameDomainDelay,
        Optional<Long> maxRequestsPerCrawl,
        Optional<Integer> maxCrawlDepth,
        TaskLoopOptions taskLoopOptions,
        Optional<ConcurrencyGovernor> concurrencySystem,
        Optional<Integer> minConcurrency,
        Optional<Integer> maxConcurrency,
        Optional<Integer> initialConcurrency,
        Optional<Integer> maxRequestsPerMinute,
        boolean keepAlive,
        Optional<SessionPool> sessionPool,
        Optional<ProxyConfiguration> proxyConfiguration,
        Duration statusMessageLoggingInterval,
        Optional<StatusMessageCallback> statusMessageCallback,
        Set<Integer> blockedStatusCodes,
        boolean retryOnBlocked,
        RobotsTxtPolicy respectRobotsTxtFile,
        Optional<SkippedRequestCallback> onSkippedRequest,
        Optional<CrawlerStatistics> statistics,
        Optional<HttpClient> httpClient,
        Optional<CrawlerScope> scope,
        Optional<String> id,
        boolean transactionalStorage,
        StorageWritePolicy storageWritePolicy,
        Set<Integer> ignoreHttpErrorStatusCodes,
        Set<Integer> additionalHttpErrorStatusCodes,
        TimeoutPolicy timeoutPolicy,
        Optional<CrawlerInstrumentation> instrumentation) {

    public static final Set<Integer> DEFAULT_BLOCKED_STATUS_CODES = Set.of(401, 403, 429);

    public BasicCrawlerOptions {
        if (requestHandlerTimeout == null || !requestHandlerTimeout.isPositive()) throw new IllegalArgumentException("requestHandlerTimeout must be > 0");
        if (maxRequestRetries < 0) throw new IllegalArgumentException("maxRequestRetries must be >= 0");
        if (sameDomainDelay == null || sameDomainDelay.isNegative()) throw new IllegalArgumentException("sameDomainDelay must be >= 0");
        if (maxRequestsPerCrawl.isPresent() && maxRequestsPerCrawl.get() < 0) throw new IllegalArgumentException("maxRequestsPerCrawl must be >= 0");
        if (maxCrawlDepth.isPresent() && maxCrawlDepth.get() < 0) throw new IllegalArgumentException("maxCrawlDepth must be >= 0");
        if (maxRequestsPerMinute.isPresent() && maxRequestsPerMinute.get() < 1) throw new IllegalArgumentException("maxRequestsPerMinute must be >= 1");
        if (concurrencySystem.isPresent() && (minConcurrency.isPresent() || maxConcurrency.isPresent() || initialConcurrency.isPresent() || maxRequestsPerMinute.isPresent())) {
            throw new IllegalArgumentException("The minConcurrency/maxConcurrency/initialConcurrency/maxRequestsPerMinute shortcuts cannot be "
                    + "combined with concurrencySystem - they configure the default ConcurrencySystem that a supplied one replaces. "
                    + "Pass them to the ConcurrencySystem constructor instead.");
        }
        if (requestManager.isPresent() && requestList.isPresent()) {
            throw new IllegalArgumentException("The requestManager option cannot be used in conjunction with requestList");
        }
        if (sessionPool.isPresent() && proxyConfiguration.isPresent()) {
            throw new IllegalArgumentException("Both sessionPool and proxyConfiguration were provided to the crawler, but a supplied pool "
                    + "ignores proxyConfiguration. Configure proxies on the pool instead, e.g. via addSession(...) or a custom createSessionFunction.");
        }
        if (id.isPresent() && !KeyValueStore.KEY_REGEX.matcher(id.get()).matches()) {
            throw new IllegalArgumentException("id must be at most 256 characters long and only contain the following characters: a-zA-Z0-9!-_.'()");
        }
        taskLoopOptions = taskLoopOptions == null ? TaskLoopOptions.none() : taskLoopOptions;
        blockedStatusCodes = blockedStatusCodes == null ? DEFAULT_BLOCKED_STATUS_CODES : Set.copyOf(blockedStatusCodes);
        respectRobotsTxtFile = respectRobotsTxtFile == null ? RobotsTxtPolicy.ignore() : respectRobotsTxtFile;
        storageWritePolicy = storageWritePolicy == null ? StorageWritePolicy.defaults() : storageWritePolicy;
        ignoreHttpErrorStatusCodes = ignoreHttpErrorStatusCodes == null ? Set.of() : Set.copyOf(ignoreHttpErrorStatusCodes);
        additionalHttpErrorStatusCodes = additionalHttpErrorStatusCodes == null ? Set.of() : Set.copyOf(additionalHttpErrorStatusCodes);
        timeoutPolicy = timeoutPolicy == null ? TimeoutPolicy.ABANDON : timeoutPolicy;
        instrumentation = instrumentation == null ? Optional.empty() : instrumentation;
    }

    public static <C extends CrawlingContext> Builder<C> builder() {
        return new Builder<>();
    }

    public static final class Builder<C extends CrawlingContext> {
        private RequestHandler<C> requestHandler;
        private ContextMiddleware<CrawlingContext, ? extends CrawlingContext> extendContext;
        private RequestLoader requestList;
        private RequestManager requestManager;
        private Duration requestHandlerTimeout = Duration.ofSeconds(60);
        private ErrorHandler<C> errorHandler;
        private ErrorHandler<C> failedRequestHandler;
        private int maxRequestRetries = 3;
        private Duration sameDomainDelay = Duration.ZERO;
        private Long maxRequestsPerCrawl;
        private Integer maxCrawlDepth;
        private TaskLoopOptions taskLoopOptions = TaskLoopOptions.none();
        private ConcurrencyGovernor concurrencySystem;
        private Integer minConcurrency;
        private Integer maxConcurrency;
        private Integer initialConcurrency;
        private Integer maxRequestsPerMinute;
        private boolean keepAlive;
        private SessionPool sessionPool;
        private ProxyConfiguration proxyConfiguration;
        private Duration statusMessageLoggingInterval = Duration.ofSeconds(10);
        private StatusMessageCallback statusMessageCallback;
        private Set<Integer> blockedStatusCodes = DEFAULT_BLOCKED_STATUS_CODES;
        private boolean retryOnBlocked;
        private RobotsTxtPolicy respectRobotsTxtFile = RobotsTxtPolicy.ignore();
        private SkippedRequestCallback onSkippedRequest;
        private CrawlerStatistics statistics;
        private HttpClient httpClient;
        private CrawlerScope scope;
        private String id;
        private boolean transactionalStorage = true;
        private StorageWritePolicy storageWritePolicy = StorageWritePolicy.defaults();
        private final Set<Integer> ignoreHttpErrorStatusCodes = new LinkedHashSet<>();
        private final Set<Integer> additionalHttpErrorStatusCodes = new LinkedHashSet<>();
        private TimeoutPolicy timeoutPolicy = TimeoutPolicy.ABANDON;
        private CrawlerInstrumentation instrumentation;

        public Builder<C> requestHandler(RequestHandler<C> v) { requestHandler = v; return this; }
        public Builder<C> extendContext(ContextMiddleware<CrawlingContext, ? extends CrawlingContext> v) { extendContext = v; return this; }
        public Builder<C> requestList(RequestLoader v) { requestList = v; return this; }
        public Builder<C> requestManager(RequestManager v) { requestManager = v; return this; }
        public Builder<C> requestHandlerTimeout(Duration v) { requestHandlerTimeout = v; return this; }
        public Builder<C> requestHandlerTimeoutSecs(long secs) { requestHandlerTimeout = Duration.ofSeconds(secs); return this; }
        public Builder<C> errorHandler(ErrorHandler<C> v) { errorHandler = v; return this; }
        public Builder<C> failedRequestHandler(ErrorHandler<C> v) { failedRequestHandler = v; return this; }
        public Builder<C> maxRequestRetries(int v) { maxRequestRetries = v; return this; }
        public Builder<C> sameDomainDelay(Duration v) { sameDomainDelay = v; return this; }
        public Builder<C> sameDomainDelaySecs(long secs) { sameDomainDelay = Duration.ofSeconds(secs); return this; }
        public Builder<C> maxRequestsPerCrawl(Long v) { maxRequestsPerCrawl = v; return this; }
        public Builder<C> maxCrawlDepth(Integer v) { maxCrawlDepth = v; return this; }
        public Builder<C> taskLoopOptions(TaskLoopOptions v) { taskLoopOptions = v; return this; }
        public Builder<C> concurrencySystem(ConcurrencyGovernor v) { concurrencySystem = v; return this; }
        public Builder<C> minConcurrency(Integer v) { minConcurrency = v; return this; }
        public Builder<C> maxConcurrency(Integer v) { maxConcurrency = v; return this; }
        public Builder<C> initialConcurrency(Integer v) { initialConcurrency = v; return this; }
        public Builder<C> maxRequestsPerMinute(Integer v) { maxRequestsPerMinute = v; return this; }
        public Builder<C> keepAlive(boolean v) { keepAlive = v; return this; }
        public Builder<C> sessionPool(SessionPool v) { sessionPool = v; return this; }
        public Builder<C> proxyConfiguration(ProxyConfiguration v) { proxyConfiguration = v; return this; }
        public Builder<C> statusMessageLoggingInterval(Duration v) { statusMessageLoggingInterval = v; return this; }
        public Builder<C> statusMessageCallback(StatusMessageCallback v) { statusMessageCallback = v; return this; }
        public Builder<C> blockedStatusCodes(Set<Integer> v) { blockedStatusCodes = v; return this; }
        public Builder<C> retryOnBlocked(boolean v) { retryOnBlocked = v; return this; }
        public Builder<C> respectRobotsTxtFile(RobotsTxtPolicy v) { respectRobotsTxtFile = v; return this; }
        public Builder<C> respectRobotsTxtFile(boolean v) { respectRobotsTxtFile = v ? RobotsTxtPolicy.respect() : RobotsTxtPolicy.ignore(); return this; }
        public Builder<C> onSkippedRequest(SkippedRequestCallback v) { onSkippedRequest = v; return this; }
        public Builder<C> statistics(CrawlerStatistics v) { statistics = v; return this; }
        public Builder<C> httpClient(HttpClient v) { httpClient = v; return this; }
        public Builder<C> scope(CrawlerScope v) { scope = v; return this; }
        public Builder<C> id(String v) { id = v; return this; }
        public Builder<C> transactionalStorage(boolean v) { transactionalStorage = v; return this; }
        public Builder<C> storageWritePolicy(StorageWritePolicy v) { storageWritePolicy = v; transactionalStorage = true; return this; }
        public Builder<C> ignoreHttpErrorStatusCodes(Set<Integer> v) { ignoreHttpErrorStatusCodes.addAll(v); return this; }
        public Builder<C> additionalHttpErrorStatusCodes(Set<Integer> v) { additionalHttpErrorStatusCodes.addAll(v); return this; }
        public Builder<C> timeoutPolicy(TimeoutPolicy v) { timeoutPolicy = v; return this; }
        public Builder<C> instrumentation(CrawlerInstrumentation v) { instrumentation = v; return this; }

        public BasicCrawlerOptions<C> build() {
            return new BasicCrawlerOptions<>(Optional.ofNullable(requestHandler), Optional.ofNullable(extendContext),
                    Optional.ofNullable(requestList), Optional.ofNullable(requestManager), requestHandlerTimeout,
                    Optional.ofNullable(errorHandler), Optional.ofNullable(failedRequestHandler), maxRequestRetries, sameDomainDelay,
                    Optional.ofNullable(maxRequestsPerCrawl), Optional.ofNullable(maxCrawlDepth), taskLoopOptions,
                    Optional.ofNullable(concurrencySystem), Optional.ofNullable(minConcurrency), Optional.ofNullable(maxConcurrency),
                    Optional.ofNullable(initialConcurrency), Optional.ofNullable(maxRequestsPerMinute), keepAlive,
                    Optional.ofNullable(sessionPool), Optional.ofNullable(proxyConfiguration), statusMessageLoggingInterval,
                    Optional.ofNullable(statusMessageCallback), blockedStatusCodes, retryOnBlocked, respectRobotsTxtFile,
                    Optional.ofNullable(onSkippedRequest), Optional.ofNullable(statistics), Optional.ofNullable(httpClient),
                    Optional.ofNullable(scope), Optional.ofNullable(id), transactionalStorage, storageWritePolicy,
                    ignoreHttpErrorStatusCodes, additionalHttpErrorStatusCodes, timeoutPolicy, Optional.ofNullable(instrumentation));
        }
    }
}
