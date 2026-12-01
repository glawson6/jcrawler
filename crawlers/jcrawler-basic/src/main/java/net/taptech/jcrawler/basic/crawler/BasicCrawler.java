package net.taptech.jcrawler.basic.crawler;

import net.taptech.jcrawler.basic.autoscaling.AutoscaledPool;
import net.taptech.jcrawler.basic.autoscaling.ConcurrencyConsumer;
import net.taptech.jcrawler.basic.autoscaling.ConcurrencyGovernor;
import net.taptech.jcrawler.basic.autoscaling.ConcurrencySystem;
import net.taptech.jcrawler.basic.errors.ContextPipelineCleanupException;
import net.taptech.jcrawler.basic.errors.ContextPipelineInitializationException;
import net.taptech.jcrawler.basic.errors.ContextPipelineInterruptedException;
import net.taptech.jcrawler.basic.errors.DownloadStartedException;
import net.taptech.jcrawler.basic.errors.MissingSessionException;
import net.taptech.jcrawler.basic.errors.NavigationSkippedException;
import net.taptech.jcrawler.basic.errors.PersistentRateLimitException;
import net.taptech.jcrawler.basic.errors.RequestHandlerException;
import net.taptech.jcrawler.basic.errors.RequestThrottledException;
import net.taptech.jcrawler.basic.errors.RetryRequestException;
import net.taptech.jcrawler.basic.instrumentation.CrawlerInstrumentation;
import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions;
import net.taptech.jcrawler.basic.links.LinkFilterPipeline;
import net.taptech.jcrawler.basic.pipeline.ContextMiddleware;
import net.taptech.jcrawler.basic.pipeline.ContextPipeline;
import net.taptech.jcrawler.basic.router.Router;
import net.taptech.jcrawler.basic.session.Session;
import net.taptech.jcrawler.basic.session.SessionPool;
import net.taptech.jcrawler.basic.statistics.CrawlerStatistics;
import net.taptech.jcrawler.basic.statistics.FinalStatistics;
import net.taptech.jcrawler.basic.statistics.StatisticState;
import net.taptech.jcrawler.basic.statistics.Statistics;
import net.taptech.jcrawler.basic.throttling.ThrottlingRequestManager;
import net.taptech.jcrawler.config.ConfigurationLoader;
import net.taptech.jcrawler.core.CancellationToken;
import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.core.Json;
import net.taptech.jcrawler.core.Log;
import net.taptech.jcrawler.core.OwnedOrInjected;
import net.taptech.jcrawler.core.TaskRunner;
import net.taptech.jcrawler.core.TimeBudget;
import net.taptech.jcrawler.errors.CriticalException;
import net.taptech.jcrawler.errors.NonRetryableException;
import net.taptech.jcrawler.errors.RequestTimeoutException;
import net.taptech.jcrawler.errors.SessionException;
import net.taptech.jcrawler.events.EventManager;
import net.taptech.jcrawler.events.EventType;
import net.taptech.jcrawler.events.PersistStateEvent;
import net.taptech.jcrawler.events.StatusMessageEvent;
import net.taptech.jcrawler.events.Subscription;
import net.taptech.jcrawler.http.HttpClient;
import net.taptech.jcrawler.http.client.JdkHttpClient;
import net.taptech.jcrawler.http.client.RetryAfter;
import net.taptech.jcrawler.http.cookies.CookieUtils;
import net.taptech.jcrawler.proxy.ProxyConfiguration;
import net.taptech.jcrawler.request.AddRequestsBatchedOptions;
import net.taptech.jcrawler.request.AddRequestsBatchedResult;
import net.taptech.jcrawler.request.PacingScope;
import net.taptech.jcrawler.request.PacingSignal;
import net.taptech.jcrawler.request.Readiness;
import net.taptech.jcrawler.request.Request;
import net.taptech.jcrawler.request.RequestManager;
import net.taptech.jcrawler.request.RequestManagerTandem;
import net.taptech.jcrawler.request.RequestOptions;
import net.taptech.jcrawler.request.RequestQueue;
import net.taptech.jcrawler.request.RequestSource;
import net.taptech.jcrawler.request.RequestState;
import net.taptech.jcrawler.storage.Dataset;
import net.taptech.jcrawler.storage.DatasetExportOptions;
import net.taptech.jcrawler.storage.DefaultStorageTransaction;
import net.taptech.jcrawler.storage.KeyValueStore;
import net.taptech.jcrawler.storage.StorageIdentifier;
import net.taptech.jcrawler.storage.StorageTransaction;
import net.taptech.jcrawler.storage.StorageTransactions;
import net.taptech.jcrawler.storage.Storages;
import net.taptech.jcrawler.utils.CsvWriter;
import net.taptech.jcrawler.utils.Hashing;
import net.taptech.jcrawler.utils.LruCache;
import net.taptech.jcrawler.utils.blocked.Blocked;
import net.taptech.jcrawler.utils.fetch.FetchOptions;
import net.taptech.jcrawler.utils.robots.RobotsTxtFetcher;
import net.taptech.jcrawler.utils.robots.RobotsTxtFile;
import net.taptech.jcrawler.utils.url.EnqueueStrategy;
import net.taptech.jcrawler.utils.url.Urls;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The foundation of every crawler: fetches requests from a {@link RequestManager}, runs them through a context
 * pipeline and the user's request handler inside a storage transaction, applies Crawlee's retry decision tree,
 * and drives the autoscaled task loop. Subclasses extend the context through a {@link ContextPipeline}.
 *
 * <p>Ported from packages/basic-crawler/src/internals/basic-crawler.ts.
 */
public class BasicCrawler<C extends CrawlingContext> {

    public static final String CRAWLEE_STATE_KEY = "CRAWLEE_STATE";
    private static final Duration SAFE_MIGRATION_WAIT = Duration.ofSeconds(20);
    private static final Set<Integer> ANONYMOUS_USE_STATE_INDICES = ConcurrentHashMap.newKeySet();

    protected final Logger log;
    protected final CrawlerScope scope;
    private final BasicCrawlerOptions<C> options;
    private volatile ContextPipeline<CrawlingContext, C> contextPipeline;
    private final ContextPipeline<PendingContext, CrawlingContext> basicPipeline;
    private final Router<C> router = Router.create();
    private final RequestHandler<C> requestHandler;
    private final Duration requestHandlerTimeout;
    protected final Duration internalTimeout;
    private final OwnedOrInjected<CrawlerStatistics> statisticsDep;
    private final OwnedOrInjected<SessionPool> sessionPoolDep;
    protected final HttpClient httpClient;
    private final boolean ownsHttpClient;
    protected final CrawlerInstrumentation instrumentation;
    protected final Optional<ProxyConfiguration> proxyConfiguration;
    private final LruCache<String, RobotsTxtFile> robotsTxtFileCache = new LruCache<>(1000);
    private final TaskRunner taskRunner;
    private final int instanceIndex;
    private final String id;
    private final boolean hasExplicitId;
    private final Object managerLock = new Object();
    private RequestManager requestManager;
    private boolean requestManagerTimeoutsApplied;
    private OwnedOrInjected<ConcurrencyGovernor> concurrencySystemDep;
    private volatile CrawlerRun run;
    private volatile boolean hasFinishedBefore;
    private final AtomicBoolean running = new AtomicBoolean();

    /** A plain crawler whose handlers receive the base {@link CrawlingContext}. */
    public static BasicCrawler<CrawlingContext> create(BasicCrawlerOptions<CrawlingContext> options) {
        return new BasicCrawler<>(options);
    }

    /**
     * For subclasses: override {@link #buildContextPipeline()} to turn the base context into the crawler-specific
     * one. The pipeline is built lazily on first use, so the override may read subclass fields.
     */
    protected BasicCrawler(BasicCrawlerOptions<C> options) {
        this.options = options;
        this.scope = options.scope().orElseGet(CrawlerScope::current);
        this.log = LoggerFactory.getLogger(getClass());
        this.instanceIndex = scope.nextCrawlerIndex();
        this.hasExplicitId = options.id().isPresent();
        this.id = options.id().orElse(String.valueOf(instanceIndex));
        this.requestHandler = options.requestHandler().orElse(router);
        this.requestHandlerTimeout = options.requestHandlerTimeout();
        this.internalTimeout = ConfigurationLoader.internalTimeout(scope.configuration(), requestHandlerTimeout);
        this.taskRunner = new TaskRunner(scope.virtualExecutor(), options.timeoutPolicy());
        this.ownsHttpClient = options.httpClient().isEmpty();
        this.instrumentation = options.instrumentation().orElse(CrawlerInstrumentation.NOOP);
        this.httpClient = options.httpClient().orElseGet(JdkHttpClient::new);
        this.proxyConfiguration = options.proxyConfiguration();
        this.statisticsDep = OwnedOrInjected.resolve(options.statistics().orElse(null), () -> new Statistics(
                Statistics.Options.builder().logMessage(getClass().getSimpleName() + " request statistics:").id(options.id().orElse(null)).build(), scope));
        this.sessionPoolDep = OwnedOrInjected.resolve(options.sessionPool().orElse(null), this::createOwnedSessionPool);
        this.basicPipeline = ContextPipeline.<PendingContext>create()
                .compose(this::checkRobotsTxt)
                .compose(this::resolveSession)
                .compose(this::createBaseContext);
        resolveInitialRequestManager();
    }

    // --- accessors ---

    public String id() { return id; }
    public CrawlerScope scope() { return scope; }
    public Logger log() { return log; }
    public Router<C> router() { return router; }
    public CrawlerStatistics statistics() { return statisticsDep.get(); }
    public SessionPool sessionPool() { return sessionPoolDep.get(); }
    public HttpClient httpClient() { return httpClient; }
    public Optional<ProxyConfiguration> proxyConfiguration() { return proxyConfiguration; }
    public BasicCrawlerOptions<C> options() { return options; }
    public boolean isRunning() { return running.get(); }
    public boolean hasFinishedBefore() { return hasFinishedBefore; }
    public Optional<ConcurrencyGovernor> concurrencySystem() { return concurrencySystemDep == null ? Optional.empty() : Optional.of(concurrencySystemDep.get()); }
    protected Duration internalTimeout() { return internalTimeout; }
    protected TaskRunner taskRunner() { return taskRunner; }
    public CrawlerInstrumentation instrumentation() { return instrumentation; }
    protected RequestHandler<C> requestHandler() { return requestHandler; }

    /**
     * The crawler-specific part of the context pipeline. The default returns the base context unchanged, which is
     * only type-correct for {@code BasicCrawler<CrawlingContext>}; subclasses override.
     */
    @SuppressWarnings("unchecked")
    protected ContextPipeline<CrawlingContext, C> buildContextPipeline() {
        return (ContextPipeline<CrawlingContext, C>) (ContextPipeline<?, ?>) ContextPipeline.<CrawlingContext>create();
    }

    /** The full context pipeline (base context to crawler context), built on first use. */
    public ContextPipeline<CrawlingContext, C> contextPipeline() {
        ContextPipeline<CrawlingContext, C> p = contextPipeline;
        if (p == null) {
            synchronized (managerLock) {
                p = contextPipeline;
                if (p == null) {
                    p = buildFinalContextPipeline(buildContextPipeline());
                    contextPipeline = p;
                }
            }
        }
        return p;
    }

    // --- construction helpers ---

    private SessionPool createOwnedSessionPool() {
        SessionPool.Options.Builder b = SessionPool.Options.builder();
        options.id().ifPresent(b::id);
        b.createSessionFunction(sessionOptions -> {
            Session.Options.Builder sb = sessionOptions.toBuilder();
            if (proxyConfiguration.isPresent() && sessionOptions.proxyInfo().isEmpty()) {
                proxyConfiguration.get().newProxyInfo(sessionOptions.id()).ifPresent(sb::proxyInfo);
            }
            return new Session(sb.build());
        });
        return new SessionPool(b.build(), scope);
    }

    private void resolveInitialRequestManager() {
        Optional<RequestManager> supplied = options.requestManager();
        boolean floorTaken = false;
        if (options.sameDomainDelay().isPositive() && supplied.isPresent()) {
            floorTaken = supplied.get().recordPacingSignal(new PacingSignal.MinIntervalEverywhere(options.sameDomainDelay(), PacingScope.REGISTRABLE_DOMAIN));
        }
        boolean pacerNeeded = options.sameDomainDelay().isPositive() && !floorTaken;
        Optional<RequestManager> writable = pacerNeeded ? Optional.of(createThrottlingManager(supplied)) : supplied;
        if (options.requestList().isPresent()) {
            requestManager = writable.map(m -> (RequestManager) new RequestManagerTandem(options.requestList().get(), m))
                    .orElseGet(() -> new RequestManagerTandem(options.requestList().get(), this::openOwnedRequestQueue));
        } else if (writable.isPresent()) {
            requestManager = writable.get();
        }
    }

    /** Wraps {@code inner} (or the owned queue) in a {@link ThrottlingRequestManager} pacing every domain by {@code sameDomainDelay}. */
    protected RequestManager createThrottlingManager(Optional<RequestManager> inner) {
        ThrottlingRequestManager.Options.Builder b = ThrottlingRequestManager.Options.builder()
                .allDomains()
                .minCrawlDelay(options.sameDomainDelay())
                .throttleBy(PacingScope.REGISTRABLE_DOMAIN)
                .id(id);
        inner.ifPresentOrElse(b::inner, () -> b.inner(this::openOwnedRequestQueue));
        return new ThrottlingRequestManager(b.build(), scope);
    }

    private RequestQueue openOwnedRequestQueue() {
        StorageIdentifier identifier = instanceIndex == 0 ? StorageIdentifier.defaultStorage() : StorageIdentifier.alias("__default_" + id + "__");
        return RequestQueue.open(scope, identifier, new RequestQueue.OpenOptions(Optional.empty(), Optional.of(httpClient)));
    }

    @SuppressWarnings("unchecked")
    private ContextPipeline<CrawlingContext, C> buildFinalContextPipeline(ContextPipeline<CrawlingContext, C> subclassPipeline) {
        ContextPipeline<CrawlingContext, C> pipeline = subclassPipeline;
        if (options.extendContext().isPresent()) {
            ContextMiddleware<CrawlingContext, ? extends CrawlingContext> extend = options.extendContext().get();
            ContextPipeline<CrawlingContext, CrawlingContext> extended = ContextPipeline.<CrawlingContext>create().compose(extend);
            pipeline = extended.chain(subclassPipeline);
        }
        return pipeline.compose((C ctx, net.taptech.jcrawler.basic.pipeline.CleanupRegistrar c) -> {
            Request request = ctx.request();
            if (!requestMatchesEnqueueStrategy(request)) {
                log.debug("Skipping request {} (starting url: {} -> loaded url: {}) because it does not match the enqueue strategy ({}).",
                        request.id().orElse("?"), request.url(), request.loadedUrl().orElse(null), request.enqueueStrategy().map(EnqueueStrategy::value).orElse(null));
                throw new ContextPipelineInterruptedException(SkippedRequestReason.REDIRECT, null);
            }
            return ctx;
        });
    }

    // --- base pipeline stages ---

    private PendingContext checkRobotsTxt(PendingContext pending, net.taptech.jcrawler.basic.pipeline.CleanupRegistrar cleanups) {
        Request request = pending.request();
        if (!isAllowedBasedOnRobotsTxtFile(request.url())) {
            log.warn("Skipping request {} ({}) because it is disallowed based on robots.txt", request.url(), request.id().orElse("?"));
            throw new ContextPipelineInterruptedException(SkippedRequestReason.ROBOTS_TXT, null);
        }
        return pending;
    }

    private PendingContext resolveSession(PendingContext pending, net.taptech.jcrawler.basic.pipeline.CleanupRegistrar cleanups) {
        Request request = pending.request();
        Session session = timeoutAndRetry(() -> {
            Optional<net.taptech.jcrawler.session.Session> existing = request.sessionId().isPresent()
                    ? sessionPool().getSession(request.sessionId().get())
                    : Optional.of(sessionPool().getPoolSession());
            if (existing.isEmpty()) {
                throw new MissingSessionException(request.sessionId().orElse(null));
            }
            return (Session) existing.get();
        }, internalTimeout, "Fetching session timed out after " + internalTimeout.toSeconds() + " seconds.");
        pending.setSession(session);
        return pending;
    }

    private CrawlingContext createBaseContext(PendingContext pending, net.taptech.jcrawler.basic.pipeline.CleanupRegistrar cleanups) {
        Session session = (Session) pending.session().orElseThrow();
        DefaultCrawlingContext ctx = new DefaultCrawlingContext(Hashing.randomObjectId(10), pending.request(), session, log, this,
                pending.timeouts(), cleanups, SendRequests.create(httpClient, pending.request(), session));
        pending.setBuilt(ctx);
        return ctx;
    }

    // --- robots ---

    private boolean isAllowedBasedOnRobotsTxtFile(String url) {
        if (!options.respectRobotsTxtFile().enabled()) {
            return true;
        }
        Optional<RobotsTxtFile> file = getRobotsTxtFileForUrl(url);
        String userAgent = options.respectRobotsTxtFile().effectiveUserAgent();
        if (file.isPresent()) {
            file.get().getCrawlDelay(userAgent).ifPresent(delay -> applyCrawlDelay(url, delay));
            return file.get().isAllowed(url, userAgent);
        }
        return true;
    }

    protected Optional<RobotsTxtFile> getRobotsTxtFileForUrl(String url) {
        if (!options.respectRobotsTxtFile().enabled()) {
            return Optional.empty();
        }
        try {
            String origin = Urls.origin(URI.create(url));
            Optional<RobotsTxtFile> cached = robotsTxtFileCache.get(origin);
            if (cached.isPresent()) {
                return cached;
            }
            Optional<net.taptech.jcrawler.session.Session> session = Optional.of(sessionPool().getPoolSession());
            RobotsTxtFile file = RobotsTxtFetcher.find(url, new HttpClientUrlFetcher(httpClient, session), FetchOptions.get(Duration.ofSeconds(30)));
            robotsTxtFileCache.put(origin, file);
            return Optional.of(file);
        } catch (IOException | RuntimeException e) {
            log.warn("Failed to fetch robots.txt for request {}: {}", url, e.toString());
            return Optional.empty();
        }
    }

    private void applyCrawlDelay(String url, Duration delay) {
        RequestManager manager = requestManagerIfResolved();
        if (manager != null && manager.recordPacingSignal(new PacingSignal.MinInterval(url, delay, PacingScope.HOSTNAME))) {
            return;
        }
        String domain = hostnameOrUrl(url);
        Log.warnOnce(log, "robots.txt for \"" + domain + "\" defines a crawl-delay of " + delay.toSeconds() + "s, but the crawler's request manager does not "
                + "pace that domain, so its requests will not be paced. Set sameDomainDelay, or pass a ThrottlingRequestManager covering \"" + domain + "\" as requestManager.");
    }

    /**
     * Records an HTTP 429 against the URL's domain. Returns true when the manager took responsibility for the
     * delay (the caller should throw {@link RequestThrottledException}).
     */
    protected boolean recordDomainRateLimit(String url, Optional<String> retryAfterHeader) {
        RequestManager manager = requestManagerIfResolved();
        Optional<Duration> wait = retryAfterHeader.flatMap(h -> RetryAfter.parse(h, Instant.now()));
        if (manager != null && manager.recordPacingSignal(new PacingSignal.RateLimited(url, wait, Optional.empty()))) {
            return true;
        }
        String domain = hostnameOrUrl(url);
        Log.warnOnce(log, "\"" + domain + "\" responded with HTTP 429 (Too Many Requests), but the crawler's request manager does not pace that domain, "
                + "so the response is handled like any other, with no per-domain delay. Set sameDomainDelay, or pass a ThrottlingRequestManager covering \""
                + domain + "\" as requestManager, to honour Retry-After and apply exponential backoff instead.");
        return false;
    }

    private static String hostnameOrUrl(String url) {
        return Urls.tryParse(url).map(URI::getHost).orElse(url);
    }

    /** Blocked status codes raise a {@link SessionException} unless {@code retryOnBlocked} handles blocking by content. */
    protected void throwOnBlockedRequest(int statusCode) {
        if (options.retryOnBlocked()) {
            return;
        }
        if (options.blockedStatusCodes().contains(statusCode)) {
            throw new SessionException("Request blocked - received " + statusCode + " status code.");
        }
    }

    protected boolean isErrorStatusCode(int status) {
        boolean exclude = options.ignoreHttpErrorStatusCodes().contains(status);
        boolean include = options.additionalHttpErrorStatusCodes().contains(status);
        return (status >= 500 && !exclude) || include;
    }

    protected boolean isProxyError(Throwable error) {
        return Blocked.isProxyError(getMessageFromError(error, false));
    }

    protected String getCookieHeaderFromRequest(Request request) {
        String upper = request.headers().get("Cookie");
        return upper == null ? "" : upper;
    }

    // --- request manager ---

    public RequestManager getRequestManager() {
        synchronized (managerLock) {
            if (requestManager == null) {
                requestManager = openOwnedRequestQueue();
            }
            if (!requestManagerTimeoutsApplied) {
                requestManagerTimeoutsApplied = true;
                Duration maxRoute = router.getMaxTimeout().orElse(Duration.ZERO);
                Duration handler = requestHandlerTimeout.compareTo(maxRoute) > 0 ? requestHandlerTimeout : maxRoute;
                Duration expected = handler.plusSeconds(5);
                requestManager.setExpectedRequestProcessingTime(expected.compareTo(Duration.ofSeconds(60)) > 0 ? expected : Duration.ofSeconds(60));
            }
            return requestManager;
        }
    }

    private RequestManager requestManagerIfResolved() {
        synchronized (managerLock) {
            return requestManager;
        }
    }

    void extendRequestProcessingTime(Request request, Duration extra) {
        RequestManager manager = requestManagerIfResolved();
        if (manager != null) {
            try {
                manager.extendRequestProcessingTime(request, extra);
            } catch (RuntimeException e) {
                log.debug("Extending the request processing time failed for {}: {}", request.url(), e.toString());
            }
        }
    }

    // --- storage helpers ---

    public void pushData(Map<String, Object> item) {
        getDataset(Optional.empty()).pushData(item);
    }

    public void pushData(List<Map<String, Object>> items, Optional<StorageIdentifier> datasetIdentifier) {
        getDataset(datasetIdentifier).pushData(items);
    }

    public Dataset getDataset(Optional<StorageIdentifier> identifier) {
        return Dataset.open(scope, identifier.orElse(StorageIdentifier.defaultStorage()));
    }

    public Map<String, Object> useState(Supplier<Map<String, Object>> defaultValue) {
        KeyValueStore kvs = KeyValueStore.open(scope, StorageIdentifier.defaultStorage());
        String key = CRAWLEE_STATE_KEY + "_" + id;
        if (!hasExplicitId) {
            ANONYMOUS_USE_STATE_INDICES.add(instanceIndex);
            if (ANONYMOUS_USE_STATE_INDICES.size() > 1) {
                Log.warnOnce(log, "Multiple crawler instances are calling useState() without an explicit `id` option. "
                        + "The crawler states are separate, but jcrawler cannot ensure correct storage mapping in case of a reboot or storage reuse. "
                        + "To fix this, provide a unique `id` option to each crawler instance.");
            }
        }
        return kvs.getAutoSavedValue(key, defaultValue);
    }

    /** Exports the default dataset to {@code path} as JSON (4-space indent) or CSV, inferring the format from the extension. */
    public List<Map<String, Object>> exportData(Path path, Optional<String> format, DatasetExportOptions exportOptions) {
        String fmt = format.map(f -> f.toLowerCase(Locale.ROOT)).orElseGet(() -> {
            String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
            return name.endsWith(".json") ? "json" : name.endsWith(".csv") ? "csv" : "";
        });
        if (fmt.isEmpty()) {
            throw new IllegalArgumentException("Failed to infer format from the path: '" + path + "'. Supported formats: json, csv");
        }
        if (!fmt.equals("json") && !fmt.equals("csv")) {
            throw new IllegalArgumentException("Unsupported format: '" + fmt + "'. Use one of json, csv");
        }
        List<Map<String, Object>> items = getDataset(Optional.empty()).export(exportOptions);
        try {
            if (path.getParent() != null) {
                Files.createDirectories(path.getParent());
            }
            if (fmt.equals("csv")) {
                Files.writeString(path, items.isEmpty() ? "" : CsvWriter.write(items, exportOptions.collectAllKeys()), StandardCharsets.UTF_8);
            } else {
                Files.writeString(path, Json.mapper().writer().with(Json.prettyPrinter().withObjectIndenter(new tools.jackson.core.util.DefaultIndenter("    ", "\n"))
                        .withArrayIndenter(new tools.jackson.core.util.DefaultIndenter("    ", "\n"))).writeValueAsString(items) + "\n", StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        log.info("Export to {} finished!", path);
        return items;
    }

    // --- adding requests ---

    public AddRequestsBatchedResult addRequests(List<? extends RequestSource> requests) {
        return addRequests(requests, EnqueueUrlsOptions.defaults());
    }

    /**
     * Adds requests through the filtering pipeline (include/exclude, strategy relative to {@code baseUrl},
     * depth, robots.txt, transform, validation) in batches; reports skips to {@code onSkippedRequest}.
     */
    public AddRequestsBatchedResult addRequests(Iterable<? extends RequestSource> requests, EnqueueUrlsOptions enqueueOptions) {
        RequestManager manager = getRequestManager();
        Optional<Long> requestLimit = calculateEnqueuedRequestLimit(enqueueOptions.limit());
        EnqueueStrategy strategy = enqueueOptions.strategy().orElse(EnqueueStrategy.ALL);
        List<LinkFilterPipeline.Skipped> skipped = new ArrayList<>();
        LinkFilterPipeline.Settings settings = new LinkFilterPipeline.Settings(enqueueOptions, strategy, options.maxCrawlDepth(),
                this::isAllowedBasedOnRobotsTxtFile, this::validateRequestOptions, s -> {
                    synchronized (skipped) {
                        skipped.add(s);
                    }
                });
        Iterable<Request> filtered = LinkFilterPipeline.filter(requests, settings);
        List<RequestSource> asSources = new ArrayList<>();
        for (Request r : filtered) {
            asSources.add(RequestSource.of(r));
        }
        AddRequestsBatchedOptions.Builder batched = AddRequestsBatchedOptions.builder()
                .forefront(enqueueOptions.forefront())
                .waitForAllRequestsToBeAdded(enqueueOptions.waitForAllRequestsToBeAdded() || requestLimit.isPresent());
        enqueueOptions.batchSize().ifPresent(batched::batchSize);
        enqueueOptions.waitBetweenBatches().ifPresent(batched::waitBetweenBatches);
        requestLimit.ifPresent(batched::maxNewRequests);
        AddRequestsBatchedResult result = manager.addRequestsBatched(asSources, batched.build());
        result.requestsOverLimit().ifPresent(over -> {
            for (RequestSource s : over) {
                String url = switch (s) {
                    case RequestSource.Url u -> u.url();
                    case RequestSource.Options o -> o.options().url();
                    case RequestSource.Ready r -> r.request().url();
                    case RequestSource.FromUrlList f -> f.requestsFromUrl();
                };
                synchronized (skipped) {
                    skipped.add(new LinkFilterPipeline.Skipped(url, Optional.empty(), SkippedRequestReason.LIMIT));
                }
            }
        });
        reportSkippedRequests(skipped, enqueueOptions, requestLimit);
        return result;
    }

    private Optional<Long> calculateEnqueuedRequestLimit(Optional<Long> explicitLimit) {
        if (options.maxRequestsPerCrawl().isEmpty()) {
            return explicitLimit;
        }
        long pending = 0;
        RequestManager manager = requestManagerIfResolved();
        if (manager != null) {
            pending = manager.getPendingCount();
        }
        long limit = Math.max(0, options.maxRequestsPerCrawl().get() - handledRequestsCount() - pending);
        return Optional.of(explicitLimit.map(l -> Math.min(limit, l)).orElse(limit));
    }

    private void reportSkippedRequests(List<LinkFilterPipeline.Skipped> skipped, EnqueueUrlsOptions enqueueOptions, Optional<Long> requestLimit) {
        List<LinkFilterPipeline.Skipped> all;
        synchronized (skipped) {
            all = new ArrayList<>(skipped);
            skipped.clear();
        }
        if (all.isEmpty()) {
            return;
        }
        List<String> robots = all.stream().filter(s -> s.reason() == SkippedRequestReason.ROBOTS_TXT).map(LinkFilterPipeline.Skipped::url).toList();
        if (!robots.isEmpty()) {
            log.warn("Some requests were skipped because they were disallowed based on the robots.txt file: {}", robots);
        }
        if (enqueueOptions.limit().isPresent() && all.stream().anyMatch(s -> s.reason() == SkippedRequestReason.LIMIT)) {
            long limit = enqueueOptions.limit().get();
            log.info(requestLimit.isPresent() && requestLimit.get() == limit
                    ? "Skipping requests in this call due to the enqueueLinks limit of " + limit + "."
                    : "Skipping requests in this call due to the remaining maxRequestsPerCrawl budget of " + requestLimit.orElse(0L) + ", which is lower than the enqueueLinks limit of " + limit + ".");
        }
        for (LinkFilterPipeline.Skipped s : all) {
            SkippedRequestCallback.SkippedRequest args = new SkippedRequestCallback.SkippedRequest(s.url(), s.reason(), Optional.empty());
            handleSkippedRequest(args);
            enqueueOptions.onSkippedRequest().ifPresent(cb -> {
                try {
                    cb.onSkipped(args);
                } catch (Exception e) {
                    throw new IllegalStateException("onSkippedRequest failed", e);
                }
            });
        }
    }

    private void handleSkippedRequest(SkippedRequestCallback.SkippedRequest skipped) {
        scope.runDetached(() -> {
            if (skipped.reason() == SkippedRequestReason.LIMIT) {
                Log.infoOnce(log, "The number of requests enqueued by the crawler reached the maxRequestsPerCrawl limit of "
                        + options.maxRequestsPerCrawl().orElse(0L) + " requests and no further requests will be added.");
            }
            if (skipped.reason() == SkippedRequestReason.DEPTH) {
                Log.infoOnce(log, "The crawler reached the maxCrawlDepth limit of " + options.maxCrawlDepth().orElse(0) + " and no further requests will be enqueued.");
            }
            if (options.onSkippedRequest().isPresent()) {
                options.onSkippedRequest().get().onSkipped(skipped);
            }
            return null;
        });
    }

    private void validateRequestOptions(RequestOptions requestOptions) {
        Optional<String> label = requestOptions.label();
        router.getSchema(label).ifPresent(validator -> {
            Map<String, Object> ud = new LinkedHashMap<>(requestOptions.userData());
            label.ifPresent(l -> ud.put("label", l));
            validator.validate(label.orElse(null), ud);
        });
    }

    // --- status messages ---

    public void setStatusMessage(String message, StatusMessageOptions statusOptions) {
        switch (statusOptions.level()) {
            case DEBUG -> log.debug(message);
            case INFO -> log.info(message);
            case WARNING -> log.warn(message);
            case ERROR -> log.error(message);
        }
        scope.eventManager().emit(EventType.STATUS_MESSAGE, new StatusMessageEvent(id, message,
                statusOptions.isStatusMessageTerminal().orElse(false), Optional.of(statusOptions.level().name())));
    }

    private ScheduledFuture<?> startPeriodicLogger() {
        StatisticState[] previous = {snapshotState()};
        long millis = Math.max(1000, options.statusMessageLoggingInterval().toMillis());
        return scope.scheduler().scheduleAtFixedRate(() -> {
            try {
                StatisticState current = statistics().state();
                long failedDelta = current.requestsFailed - previous[0].requestsFailed;
                StatisticState previousState = previous[0];
                previous[0] = snapshotState();
                String message;
                if (failedDelta > 0) {
                    message = "Experiencing problems, " + failedDelta + " failed requests in the past " + options.statusMessageLoggingInterval().toSeconds() + " seconds.";
                } else {
                    RequestManager manager = requestManagerIfResolved();
                    long total = manager == null ? 0 : manager.getTotalCount();
                    message = "Crawled " + current.requestsSucceeded + (total > 0 ? "/" + total : "") + " pages, " + current.requestsFailed
                            + " failed requests, desired concurrency " + concurrencySystem().map(ConcurrencyGovernor::desiredConcurrency).orElse(0) + ".";
                }
                if (options.statusMessageCallback().isPresent()) {
                    options.statusMessageCallback().get().onStatus(new StatusMessageCallback.StatusUpdate(this, current, previousState, message));
                } else {
                    setStatusMessage(message, StatusMessageOptions.debug());
                }
            } catch (Exception e) {
                log.debug("status message failed", e);
            }
        }, millis, millis, TimeUnit.MILLISECONDS);
    }

    private StatisticState snapshotState() {
        StatisticState s = new StatisticState();
        StatisticState current = statistics().state();
        s.requestsFailed = current.requestsFailed;
        s.requestsSucceeded = current.requestsSucceeded;
        return s;
    }

    // --- run ---

    public FinalStatistics run() {
        return run(List.of(), EnqueueUrlsOptions.defaults());
    }

    public FinalStatistics run(List<String> urls) {
        return run(urls.stream().map(RequestSource::of).toList(), EnqueueUrlsOptions.defaults());
    }

    /** Runs the crawl to completion and returns the final statistics. A second call continues the same queue. */
    public FinalStatistics run(List<? extends RequestSource> requests, EnqueueUrlsOptions enqueueOptions) {
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("This crawler instance is already running, you can add more requests to it via crawler.addRequests().");
        }
        CrawlerInstrumentation.Span runSpan = instrumentation.startRun(this);
        try {
            return scope.runDetached(() -> doRun(requests, enqueueOptions));
        } catch (RuntimeException e) {
            runSpan.error(e);
            throw e;
        } finally {
            runSpan.close();
            running.set(false);
        }
    }

    private FinalStatistics doRun(List<? extends RequestSource> requests, EnqueueUrlsOptions enqueueOptions) {
        concurrencySystemDep = OwnedOrInjected.resolve(options.concurrencySystem().orElse(null), this::createDefaultConcurrencySystem);
        ConcurrencyGovernor governor = concurrencySystemDep.get();
        AutoscaledPool pool = new AutoscaledPool(AutoscaledPool.Options.builder()
                .runTask(this::runTask)
                .isTaskReady(this::isTaskReady)
                .isFinished(this::isFinished)
                .governor(governor)
                .consumer(new ConcurrencyConsumer(id))
                .scope(scope)
                .build());
        CrawlerRun currentRun = new CrawlerRun(log, scope, pool);
        this.run = currentRun;
        try {
            if (hasFinishedBefore) {
                if (statisticsDep.isOwned() && statistics() instanceof Statistics s) {
                    s.reset();
                    s.resetStore();
                }
                if (sessionPoolDep.isOwned()) {
                    sessionPool().reset();
                    sessionPool().resetStore();
                }
            }
            Storages.purgeDefaultStorages(scope, true);
            if (!requests.isEmpty()) {
                addRequests(requests, enqueueOptions);
            }
            if (concurrencySystemDep.isOwned() && governor instanceof ConcurrencySystem cs) {
                cs.start();
            }
            init();
            statistics().startCapturing();
        } catch (RuntimeException e) {
            try {
                teardown();
            } catch (RuntimeException teardownError) {
                log.error("Cleaning up after a failed crawler startup failed.", teardownError);
            }
            currentRun.finish();
            stopOwnedConcurrencySystem();
            throw e;
        }
        ScheduledFuture<?> periodicLogger = startPeriodicLogger();
        setStatusMessage("Starting the crawler.", StatusMessageOptions.info());
        Thread shutdownHook = new Thread(() -> {
            log.warn("Pausing... To resume, run again with CRAWLEE_PURGE_ON_START=0");
            pauseOnMigration();
            currentRun.abort();
        }, "jcrawler-shutdown-" + id);
        boolean hookInstalled = installShutdownHook(shutdownHook);
        EventManager events = scope.eventManager();
        events.init();
        Subscription migrating = events.on(EventType.MIGRATING, Object.class, e -> pauseOnMigration());
        Subscription aborting = events.on(EventType.ABORTING, Object.class, e -> pauseOnMigration());
        FinalStatistics stats;
        try {
            currentRun.dispatchRequests();
        } finally {
            try {
                statistics().stopCapturing();
            } catch (RuntimeException e) {
                log.warn("Stopping statistics capture failed: {}", e.toString());
            }
            teardown();
            if (hookInstalled) {
                try {
                    Runtime.getRuntime().removeShutdownHook(shutdownHook);
                } catch (IllegalStateException ignored) {
                    // JVM is shutting down
                }
            }
            migrating.close();
            aborting.close();
            stats = statistics().finalStatistics();
            log.info("Final request statistics: {}", Json.stringify(stats));
            if (stats.requestsSucceeded() + stats.requestsFailed() == 0) {
                long alreadyHandled = 0;
                try {
                    RequestManager manager = requestManagerIfResolved();
                    alreadyHandled = manager == null ? 0 : manager.getHandledCount();
                } catch (RuntimeException ignored) {
                    // best effort
                }
                if (alreadyHandled > 0) {
                    Log.warnOnce(log, "This crawl processed no requests - the request manager holds " + alreadyHandled + " request"
                            + (alreadyHandled == 1 ? "" : "s") + ", all of them already handled, and a failed request counts as handled too. "
                            + "Nothing empties a queue between runs, so to crawl them again, purge it (queue.purge()) or use a fresh one "
                            + "(e.g. RequestQueue.open(scope, StorageIdentifier.alias(\"second-run\"))) with a freshly created crawler instance.");
                }
            }
            if (statistics().errorTracker().total() != 0) {
                List<String> mostCommon = statistics().errorTracker().getMostPopularErrors(3).stream()
                        .map(e -> e.getKey() + "x: " + e.getValue().get(e.getValue().size() - 1).trim() + " (" + e.getValue().get(0) + ")").toList();
                log.info("Error analysis: totalErrors={} uniqueErrors={} mostCommonErrors={}", statistics().errorTracker().total(),
                        statistics().errorTracker().getUniqueErrorCount(), mostCommon);
            }
            try {
                scope.storageBackend().teardown();
            } catch (RuntimeException e) {
                log.warn("Storage backend teardown failed: {}", e.toString());
            }
            periodicLogger.cancel(false);
            setStatusMessage("Finished! Total " + (stats.requestsSucceeded() + stats.requestsFailed()) + " requests: "
                    + stats.requestsSucceeded() + " succeeded, " + stats.requestsFailed() + " failed.", StatusMessageOptions.terminal(StatusMessageOptions.Level.INFO));
            currentRun.finish();
            stopOwnedConcurrencySystem();
            hasFinishedBefore = true;
        }
        return stats;
    }

    private boolean installShutdownHook(Thread hook) {
        try {
            Runtime.getRuntime().addShutdownHook(hook);
            return true;
        } catch (IllegalStateException | SecurityException e) {
            return false;
        }
    }

    private void stopOwnedConcurrencySystem() {
        if (concurrencySystemDep != null && concurrencySystemDep.isOwned() && concurrencySystemDep.get() instanceof ConcurrencySystem cs) {
            cs.stop();
        }
    }

    protected ConcurrencySystem createDefaultConcurrencySystem() {
        ConcurrencySystem.Options.Builder b = ConcurrencySystem.Options.builder();
        customizeConcurrencySystem(b);
        options.minConcurrency().ifPresent(b::minConcurrency);
        options.maxConcurrency().ifPresent(b::maxConcurrency);
        options.initialConcurrency().ifPresent(b::desiredConcurrency);
        options.maxRequestsPerMinute().ifPresent(b::maxTasksPerMinute);
        ConcurrencySystem.Options built = b.build();
        if (built.desiredConcurrency().isPresent() && built.desiredConcurrency().get() > built.maxConcurrency()) {
            built = b.desiredConcurrency(built.maxConcurrency()).build();
        }
        if (built.desiredConcurrency().isPresent() && built.desiredConcurrency().get() < built.minConcurrency()) {
            built = b.desiredConcurrency(built.minConcurrency()).build();
        }
        return new ConcurrencySystem(built, scope);
    }

    /**
     * Subclass hook applied before the option shortcuts (HTTP crawlers raise the starting concurrency and retune the
     * scheduler-lag signal), so explicit options still win.
     */
    protected void customizeConcurrencySystem(ConcurrencySystem.Options.Builder builder) {
    }

    /** Called once per run after the governor started and before capturing statistics. */
    protected void init() {
        Duration phases = getNavigationTimeout().plus(resolveRequestHandlerTimeout(Optional.empty()));
        if (internalTimeout.compareTo(phases) < 0) {
            log.warn("CRAWLEE_INTERNAL_TIMEOUT ({}s) is shorter than the navigation and request handler timeouts combined ({}s); "
                    + "it will be raised per request so it does not cut them short.", internalTimeout.toSeconds(), phases.toSeconds());
        }
        getRequestManager();
        contextPipeline();
    }

    /** Navigation window; zero for the basic crawler. */
    protected Duration getNavigationTimeout() {
        return Duration.ZERO;
    }

    private Duration resolveRequestHandlerTimeout(Optional<String> label) {
        return router.getTimeout(label).orElse(requestHandlerTimeout);
    }

    public void stop() {
        stop("The crawler has been gracefully stopped.");
    }

    public void stop(String reason) {
        CrawlerRun r = run;
        if (r == null || !r.isLive()) {
            log.warn("Cannot stop a crawler that is not running.");
            return;
        }
        r.stop(reason);
    }

    public void pause(Optional<Duration> timeout) {
        CrawlerRun r = run;
        if (r == null || !r.isDispatching()) {
            log.warn("Cannot pause a crawler that is not running.");
            return;
        }
        r.pause(timeout);
    }

    public void resume() {
        CrawlerRun r = run;
        if (r == null || !r.isDispatching()) {
            log.warn("Cannot resume a crawler that is not running.");
            return;
        }
        r.resume();
    }

    private void pauseOnMigration() {
        CrawlerRun r = run;
        if (r != null && r.isDispatching()) {
            try {
                r.pause(Optional.of(SAFE_MIGRATION_WAIT));
            } catch (net.taptech.jcrawler.basic.errors.PoolPauseTimeoutException e) {
                log.error("The crawler was paused due to migration to another host, but some requests did not finish in time. "
                        + "Those requests' results may be duplicated.");
            }
        }
        statistics().persistState();
    }

    /** Per-run cleanup: tears down the owned session pool, persists state and ends the task loop. */
    public void teardown() {
        if (sessionPoolDep.isOwned()) {
            sessionPool().teardown();
        }
        EventManager events = scope.eventManager();
        events.emit(EventType.PERSIST_STATE, new PersistStateEvent(false));
        events.waitForAllListenersToComplete();
        CrawlerRun r = run;
        if (r != null) {
            r.end();
        }
    }

    /** Releases the crawler without waiting for in-flight requests. */
    public void destroy() {
        CrawlerRun r = run;
        if (r != null) {
            r.end();
        }
        if (ownsHttpClient) {
            httpClient.close();
        }
    }

    // --- task loop ---

    private long handledRequestsCount() {
        StatisticState s = statistics().state();
        return s.requestsSucceeded + s.requestsFailed;
    }

    private boolean isMaxPagesExceeded() {
        return options.maxRequestsPerCrawl().isPresent() && options.maxRequestsPerCrawl().get() <= handledRequestsCount();
    }

    private boolean isTaskReady() throws Exception {
        CrawlerRun r = run;
        if (isMaxPagesExceeded()) {
            if (r != null) {
                r.logOnce("shuttingDown", "Crawler reached the maxRequestsPerCrawl limit of " + options.maxRequestsPerCrawl().get()
                        + " requests and will shut down soon. Requests that are in progress will be allowed to finish.");
            }
            return false;
        }
        if (r != null && r.stopRequested()) {
            r.logOnce("shuttingDown", "No new requests are allowed because the stop() method has been called. Ongoing requests will be allowed to complete.");
            return false;
        }
        if (options.taskLoopOptions().isTaskReady().isPresent()) {
            return options.taskLoopOptions().isTaskReady().get().call();
        }
        RequestManager manager = requestManagerIfResolved();
        if (manager == null) {
            return false;
        }
        Readiness state = manager.checkReadiness();
        if (state instanceof Readiness.Waiting w && w.readyAt().isPresent() && r != null) {
            r.scheduleWake(w.readyAt().get());
        }
        return state instanceof Readiness.Ready;
    }

    private boolean isFinished() throws Exception {
        CrawlerRun r = run;
        if (isMaxPagesExceeded()) {
            log.info("Earlier, the crawler reached the maxRequestsPerCrawl limit of {} requests and all requests that were in progress at that time have now finished. "
                    + "In total, the crawler processed {} requests and will shut down.", options.maxRequestsPerCrawl().get(), handledRequestsCount());
            return true;
        }
        if (r != null && r.stopRequested()) {
            log.info("The crawler has finished all the remaining ongoing requests and will shut down now.");
            return true;
        }
        RequestManager manager = requestManagerIfResolved();
        Readiness state = manager == null ? null : manager.checkReadiness();
        if (state instanceof Readiness.Stalled stalled && !options.keepAlive()) {
            throw new PersistentRateLimitException("Giving up: " + stalled.reason());
        }
        if (options.keepAlive()) {
            return false;
        }
        boolean finished;
        if (options.taskLoopOptions().isFinished().isPresent()) {
            finished = options.taskLoopOptions().isFinished().get().call();
            if (finished) {
                log.info("Crawler's custom isFinishedFunction() returned true, the crawler will shut down.");
            }
        } else {
            finished = state == null || state instanceof Readiness.Finished;
            if (finished) {
                log.info("All requests from the queue have been processed, the crawler will shut down.");
            }
        }
        return finished;
    }

    private Optional<Request> resolveRequest() {
        RequestManager manager = getRequestManager();
        Optional<Request> fetched = taskRunner.run(TimeBudget.of(internalTimeout), CancellationToken.create(),
                "Fetching next request timed out after " + internalTimeout.toSeconds() + " seconds.", manager::fetchNextRequest);
        fetched.ifPresent(r -> r.setLoadedUrl(null));
        return fetched;
    }

    private void runTask(String taskId) throws Exception {
        RequestManager source = getRequestManager();
        Optional<Request> fetched = resolveRequest();
        if (fetched.isEmpty()) {
            return;
        }
        Request request = fetched.get();
        statistics().recordRequestStart(statsId(request));
        Duration handlerTimeout = resolveRequestHandlerTimeout(request.label());
        Duration phases = getNavigationTimeout().plus(handlerTimeout);
        Duration internal = internalTimeout.compareTo(phases) > 0 ? internalTimeout : phases;
        RequestTimeouts timeouts = new RequestTimeouts(internal, handlerTimeout);
        PendingContext pending = new PendingContext(request, timeouts);
        CrawlerInstrumentation.Span requestSpan = instrumentation.startHandleRequest(request);
        try {
            runInStorageTransaction(() -> {
                withRequestTimeout(pending, () -> basicPipeline.chain(contextPipeline()).call(pending,
                        ctx -> handleRequest(ctx, pending, source),
                        error -> handleRequestFailure(error, pending, source)));
                return null;
            });
        } catch (RuntimeException error) {
            Throwable unwrapped = unwrapError(error);
            if (unwrapped instanceof SessionException || timeouts.timedOut()) {
                requestFunctionErrorHandler(unwrapped, pending, source);
                if (!errorAbsolvesSession(unwrapped)) {
                    pending.session().ifPresent(net.taptech.jcrawler.session.Session::markBad);
                }
                return;
            }
            requestSpan.error(unwrapped);
            if (unwrapped instanceof RuntimeException re) {
                throw re;
            }
            throw error;
        } finally {
            requestSpan.close();
        }
    }

    private String statsId(Request request) {
        return request.id().orElse(request.uniqueKey());
    }

    private void withRequestTimeout(PendingContext pending, Runnable work) {
        RequestTimeouts t = pending.timeouts();
        try {
            taskRunner.run(t.internal(), t.cancel(), "Request timed out after " + t.internal().remaining().toSeconds() + " seconds ("
                    + pending.request().id().orElse("?") + ").", () -> {
                work.run();
                return null;
            });
        } catch (RequestTimeoutException e) {
            t.markTimedOut();
            throw e;
        }
    }

    private <T> T runInStorageTransaction(Callable<T> body) {
        if (!options.transactionalStorage()) {
            try {
                return body.call();
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Exception e) {
                throw new TaskRunner.TaskFailedException(e);
            }
        }
        DefaultStorageTransaction tx = new DefaultStorageTransaction(scope, options.storageWritePolicy(), internalTimeout);
        boolean threw = true;
        try {
            T result = StorageTransactions.runIn(tx, body);
            threw = false;
            return result;
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Exception e) {
            throw new TaskRunner.TaskFailedException(e);
        } finally {
            if (tx.state() == StorageTransaction.State.OPEN) {
                if (!threw) {
                    log.error("Internal error: a storage transaction was still open after the request pipeline returned normally. Its writes are being discarded.");
                }
                tx.rollback();
            }
            tx.dispose();
        }
    }

    /** Runs the user's request handler under the handler budget. Subclasses may override to add bookkeeping. */
    protected void runRequestHandler(C context) throws Exception {
        RequestTimeouts t = timeoutsOf(context);
        CrawlerInstrumentation.Span span = instrumentation.startRequestHandler(context.request());
        try {
            taskRunner.run(t.handler(), t.cancel(), "requestHandler timed out after " + t.handler().remaining().toSeconds() + " seconds ("
                    + context.request().id().orElse("?") + ").", () -> {
                requestHandler.handle(context);
                return null;
            });
        } catch (Exception e) {
            span.error(e);
            throw e;
        } finally {
            span.close();
        }
    }

    /** The time budgets of the request a context belongs to. */
    protected RequestTimeouts timeoutsOf(CrawlingContext ctx) {
        return DelegatingCrawlingContext.find(ctx, DefaultCrawlingContext.class).map(DefaultCrawlingContext::timeouts)
                .orElseThrow(() -> new IllegalStateException("context does not wrap the base context"));
    }

    private void handleRequest(C context, PendingContext pending, RequestManager source) throws Exception {
        RequestTimeouts t = pending.timeouts();
        if (t.timedOut()) {
            return;
        }
        Request request = context.request();
        request.setState(RequestState.REQUEST_HANDLER);
        runRequestHandler(context);
        if (t.timedOut()) {
            return;
        }
        StorageTransactions.current().ifPresent(StorageTransaction::commit);
        timeoutAndRetry(() -> source.markRequestAsHandled(request), internalTimeout,
                "Marking request " + request.url() + " (" + request.id().orElse("?") + ") as handled timed out after " + internalTimeout.toSeconds() + " seconds.");
        statistics().recordRequestSuccess(statsId(request), request.retryCount());
        request.setState(RequestState.DONE);
        context.session().markGood();
    }

    private void handleRequestFailure(Throwable rawError, PendingContext pending, RequestManager source) {
        StorageTransactions.current().ifPresent(StorageTransaction::rollback);
        if (pending.timeouts().timedOut()) {
            return;
        }
        Throwable unwrapped = unwrapError(rawError);
        Throwable err = unwrapped instanceof ContextPipelineInterruptedException interrupted
                ? trySkipRequest(interrupted, pending.request(), source).orElse(null)
                : unwrapped;
        if (err != null) {
            runErrorHandler(err, pending, source);
        }
    }

    private void runErrorHandler(Throwable err, PendingContext pending, RequestManager source) {
        Request request = pending.request();
        int retryCountBefore = request.retryCount();
        try {
            request.setState(RequestState.ERROR_HANDLER);
            taskRunner.run(TimeBudget.of(internalTimeout), CancellationToken.create(),
                    "Handling request failure of " + request.url() + " (" + request.id().orElse("?") + ") timed out after " + internalTimeout.toSeconds() + " seconds.",
                    () -> {
                        requestFunctionErrorHandler(err, pending, source);
                        return null;
                    });
            if (request.state() != RequestState.SKIPPED) {
                request.setState(RequestState.DONE);
            }
        } catch (RuntimeException secondary) {
            Throwable unwrappedSecondary = unwrapError(secondary);
            boolean timedOut = unwrappedSecondary instanceof RequestTimeoutException;
            request.setState(RequestState.ERROR);
            if (timedOut) {
                log.warn(unwrappedSecondary.getMessage());
                if (request.retryCount() == retryCountBefore) {
                    request.setRetryCount(request.retryCount() + 1);
                }
            } else if (!(unwrappedSecondary instanceof CriticalException)) {
                log.error("An exception occurred during handling of failed request. This places the crawler and its underlying storages "
                        + "into an unknown state and crawling will be terminated.", unwrappedSecondary);
            }
            try {
                taskRunner.run(TimeBudget.of(internalTimeout), CancellationToken.create(),
                        "Reclaiming request " + request.url() + " (" + request.id().orElse("?") + ") timed out.", () -> source.reclaimRequest(request, false));
            } catch (RuntimeException ignored) {
                // best effort
            }
            if (!timedOut) {
                if (unwrappedSecondary instanceof RuntimeException re) {
                    throw re;
                }
                throw secondary;
            }
        }
        if (!errorAbsolvesSession(err)) {
            pending.session().ifPresent(net.taptech.jcrawler.session.Session::markBad);
        }
    }

    /** Crawlee's retry decision tree. */
    private void requestFunctionErrorHandler(Throwable error, PendingContext pending, RequestManager source) {
        CrawlerInstrumentation.Span span = instrumentation.startErrorHandler(pending.request(), error);
        try {
            doRequestFunctionErrorHandler(error, pending, source);
        } catch (RuntimeException e) {
            span.error(e);
            throw e;
        } finally {
            span.close();
        }
    }

    private void doRequestFunctionErrorHandler(Throwable error, PendingContext pending, RequestManager source) {
        Request request = pending.request();
        if (error instanceof RequestThrottledException) {
            log.debug("Deferring request because its domain is rate-limiting us. {} id={} url={}", error.getMessage(), request.id().orElse("?"), request.url());
            source.reclaimRequest(request, true);
            return;
        }
        request.pushErrorMessage(error, !scope.configuration().verboseLog());
        if (error instanceof CriticalException ce) {
            throw ce;
        }
        boolean retry = canRequestBeRetried(request, error);
        if (retry) {
            statistics().errorTrackerRetry().add(error);
            if (options.errorHandler().isPresent()) {
                try {
                    options.errorHandler().get().handle(builtContext(pending), error);
                } catch (ContextPipelineInterruptedException handlerSkip) {
                    Optional<Throwable> skipError = trySkipRequest(handlerSkip, request, source);
                    if (skipError.isEmpty()) {
                        return;
                    }
                    log.warn("Skipping request {} failed, retrying it instead: {}", request.url(), skipError.get().getMessage());
                } catch (RuntimeException handlerError) {
                    throw handlerError;
                } catch (Exception handlerError) {
                    throw new TaskRunner.TaskFailedException(handlerError);
                }
            }
            if (error instanceof SessionException) {
                pending.session().ifPresent(net.taptech.jcrawler.session.Session::retire);
            }
            if (!request.noRetry()) {
                request.setRetryCount(request.retryCount() + 1);
                statistics().registerRetry(request.retryCount());
                log.warn("Reclaiming failed request back to the list or queue. {} id={} url={} retryCount={}",
                        getMessageFromError(error, false), request.id().orElse("?"), request.url(), request.retryCount());
                source.reclaimRequest(request, false);
                return;
            }
        }
        if (error instanceof SessionException) {
            pending.session().ifPresent(net.taptech.jcrawler.session.Session::retire);
        }
        statistics().errorTracker().add(error);
        captureErrorSnapshot(error, pending);
        source.markRequestAsHandled(request);
        statistics().recordRequestFailure(statsId(request), request.retryCount());
        handleFailedRequestHandler(pending, error);
    }

    /** Subclasses with page content override to feed the error snapshotter. */
    protected void captureErrorSnapshot(Throwable error, PendingContext pending) {
    }

    @SuppressWarnings("unchecked")
    private C builtContext(PendingContext pending) {
        CrawlingContext built = pending.built().orElse(null);
        if (built == null) {
            throw new IllegalStateException("The crawling context was not built before the error handler ran (the error happened in the base pipeline)");
        }
        return (C) built;
    }

    private Optional<Throwable> trySkipRequest(ContextPipelineInterruptedException error, Request request, RequestManager source) {
        try {
            SkippedRequestCallback.SkippedRequest args = new SkippedRequestCallback.SkippedRequest(request.url(), error.reason(), error.skipMessage());
            taskRunner.run(TimeBudget.of(internalTimeout), CancellationToken.create(),
                    "onSkippedRequest for " + request.url() + " (" + request.id().orElse("?") + ") timed out after " + internalTimeout.toSeconds() + " seconds.",
                    () -> {
                        handleSkippedRequest(args);
                        return null;
                    });
            request.setState(RequestState.SKIPPED);
            request.setNoRetry(true);
            timeoutAndRetry(() -> source.markRequestAsHandled(request), internalTimeout,
                    "Marking request " + request.url() + " (" + request.id().orElse("?") + ") as handled timed out after " + internalTimeout.toSeconds() + " seconds.");
            statistics().discardRequestRecord(statsId(request));
            return Optional.empty();
        } catch (RuntimeException settleError) {
            return Optional.of(unwrapError(settleError));
        }
    }

    private void handleFailedRequestHandler(PendingContext pending, Throwable error) {
        Request request = pending.request();
        CrawlerInstrumentation.Span span = instrumentation.startFailedRequestHandler(request, error);
        try {
            doHandleFailedRequestHandler(pending, error);
        } catch (RuntimeException e) {
            span.error(e);
            throw e;
        } finally {
            span.close();
        }
    }

    private void doHandleFailedRequestHandler(PendingContext pending, Throwable error) {
        Request request = pending.request();
        log.error("Request failed and reached maximum retries. {} id={} url={} method={} uniqueKey={}", getMessageFromError(error, true),
                request.id().orElse("?"), request.url(), request.method(), request.uniqueKey());
        if (options.failedRequestHandler().isPresent()) {
            try {
                options.failedRequestHandler().get().handle(builtContext(pending), error);
            } catch (ContextPipelineInterruptedException skip) {
                log.warn("skipRequest() has no effect in failedRequestHandler, request {} ({}) has already failed.", request.url(), request.id().orElse("?"));
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new TaskRunner.TaskFailedException(e);
            }
        }
    }

    protected String getMessageFromError(Throwable error, boolean forceStack) {
        if (error instanceof RequestTimeoutException) {
            return scope.configuration().verboseLog() ? stackOf(error) : String.valueOf(error.getMessage());
        }
        if (scope.configuration().verboseLog() || forceStack) {
            return stackOf(error);
        }
        StackTraceElement[] stack = error.getStackTrace();
        String userLine = null;
        for (StackTraceElement e : stack) {
            String cls = e.getClassName();
            if (!cls.startsWith("java.") && !cls.startsWith("jdk.") && !cls.startsWith("net.taptech.jcrawler.")) {
                userLine = "at " + e;
                break;
            }
        }
        String message = error.getMessage() == null ? error.toString() : error.getMessage();
        return userLine == null ? message : message + "\n" + userLine;
    }

    private static String stackOf(Throwable t) {
        StringBuilder sb = new StringBuilder(t.toString());
        for (StackTraceElement e : t.getStackTrace()) {
            sb.append("\n\tat ").append(e);
        }
        return sb.toString();
    }

    private static boolean errorAbsolvesSession(Throwable error) {
        return error instanceof SessionException || error instanceof RequestThrottledException
                || error instanceof ContextPipelineInterruptedException || error instanceof DownloadStartedException;
    }

    private boolean canRequestBeRetried(Request request, Throwable error) {
        if (request.noRetry() || error instanceof NonRetryableException) {
            return false;
        }
        if (error instanceof RetryRequestException) {
            return true;
        }
        int max = request.maxRetries().orElse(options.maxRequestRetries());
        return request.retryCount() < max;
    }

    private static Throwable unwrapError(Throwable error) {
        if ((error instanceof RequestHandlerException || error instanceof ContextPipelineInitializationException
                || error instanceof ContextPipelineCleanupException || error instanceof TaskRunner.TaskFailedException) && error.getCause() != null) {
            return unwrapError(error.getCause());
        }
        return error;
    }

    private <T> T timeoutAndRetry(Callable<T> body, Duration timeout, String message) {
        int maxRetries = 3;
        RuntimeException last = null;
        for (int attempt = 1; attempt <= maxRetries + 1; attempt++) {
            try {
                return taskRunner.run(TimeBudget.of(timeout), CancellationToken.create(), message, body);
            } catch (RuntimeException e) {
                last = e;
                if (attempt <= maxRetries) {
                    log.warn("{} (retrying {}/{})", e.getMessage(), attempt, maxRetries);
                }
            }
        }
        throw last;
    }

    private boolean requestMatchesEnqueueStrategy(Request request) {
        Optional<String> loadedUrl;
        try {
            loadedUrl = request.loadedUrl();
        } catch (NavigationSkippedException e) {
            return true;
        }
        Optional<EnqueueStrategy> strategy = request.enqueueStrategy();
        if (strategy.isEmpty() || loadedUrl.isEmpty()) {
            return true;
        }
        Optional<URI> loaded = Urls.tryParse(loadedUrl.get());
        Optional<URI> original = Urls.tryParse(request.url());
        if (loaded.isEmpty() || original.isEmpty()) {
            return true;
        }
        return strategy.get().matches(loaded.get(), original.get());
    }

    /** Helper for subclasses: merge mixed-case cookie headers. */
    protected static String mergeCookieHeaders(String url, List<String> headers) {
        return CookieUtils.mergeCookies(URI.create(url), headers);
    }
}
