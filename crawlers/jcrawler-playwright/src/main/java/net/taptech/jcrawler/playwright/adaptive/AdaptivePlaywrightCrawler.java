package net.taptech.jcrawler.playwright.adaptive;

import com.microsoft.playwright.Page;
import com.microsoft.playwright.Response;
import net.taptech.jcrawler.basic.crawler.BasicCrawler;
import net.taptech.jcrawler.basic.crawler.BasicCrawlerOptions;
import net.taptech.jcrawler.basic.crawler.CrawlingContext;
import net.taptech.jcrawler.basic.crawler.DelegatingCrawlingContext;
import net.taptech.jcrawler.basic.crawler.RequestTimeouts;
import net.taptech.jcrawler.basic.errors.ContextPipelineInitializationException;
import net.taptech.jcrawler.basic.errors.ContextPipelineInterruptedException;
import net.taptech.jcrawler.basic.errors.RequestHandlerException;
import net.taptech.jcrawler.basic.links.BaseUrlResolver;
import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions;
import net.taptech.jcrawler.basic.links.ExtractLinksOptions;
import net.taptech.jcrawler.basic.pipeline.CleanupRegistrar;
import net.taptech.jcrawler.basic.pipeline.ContextPipeline;
import net.taptech.jcrawler.basic.router.Router;
import net.taptech.jcrawler.basic.statistics.PersistenceOptions;
import net.taptech.jcrawler.basic.statistics.Statistics;
import net.taptech.jcrawler.browser.NavigationOptions;
import net.taptech.jcrawler.core.CancellationToken;
import net.taptech.jcrawler.core.OwnedOrInjected;
import net.taptech.jcrawler.core.TimeBudget;
import net.taptech.jcrawler.http.HttpHeaders;
import net.taptech.jcrawler.http.HttpResponse;
import net.taptech.jcrawler.http.crawler.HttpCrawlerOptions;
import net.taptech.jcrawler.jsoup.JsoupCrawler;
import net.taptech.jcrawler.jsoup.JsoupCrawlingContext;
import net.taptech.jcrawler.playwright.PlaywrightCrawler;
import net.taptech.jcrawler.playwright.PlaywrightCrawlerOptions;
import net.taptech.jcrawler.playwright.PlaywrightCrawlingContext;
import net.taptech.jcrawler.request.AddRequestsBatchedResult;
import net.taptech.jcrawler.request.Request;
import net.taptech.jcrawler.request.RequestSource;
import net.taptech.jcrawler.storage.DefaultStorageTransaction;
import net.taptech.jcrawler.utils.MutationJournal;
import net.taptech.jcrawler.utils.url.EnqueueStrategy;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.slf4j.Logger;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Runs the request handler over plain HTTP when the page is predicted to render statically, falls back to a
 * browser otherwise, and periodically runs both to learn. Each attempt writes into its own storage transaction;
 * only the winning attempt's writes, request/state changes and log lines are kept.
 *
 * <p>Ported from packages/playwright-crawler/src/internals/adaptive-playwright-crawler.ts.
 */
public class AdaptivePlaywrightCrawler extends BasicCrawler<AdaptivePlaywrightCrawlingContext> {

    public static final String HTTP_ONLY_RUNS = "httpOnlyRequestHandlerRuns";
    public static final String BROWSER_RUNS = "browserRequestHandlerRuns";
    public static final String MISPREDICTIONS = "renderingTypeMispredictions";

    private final AdaptivePlaywrightCrawlerOptions adaptiveOptions;
    private final OwnedOrInjected<RenderingTypePredictorApi> predictor;
    private final ResultChecker resultChecker;
    private final java.util.function.BiPredicate<Throwable, CrawlingContext> shouldPropagateError;
    private final ResultComparator resultComparator;
    private final JsoupCrawler staticCrawler;
    private final PlaywrightCrawler browserCrawler;
    private volatile ContextPipeline<CrawlingContext, AdaptivePlaywrightCrawlingContext> staticPipeline;
    private volatile ContextPipeline<CrawlingContext, AdaptivePlaywrightCrawlingContext> browserPipeline;
    private final Set<CompletableFuture<?>> activeDetections = ConcurrentHashMap.newKeySet();
    private volatile boolean shutDown;

    public AdaptivePlaywrightCrawler(AdaptivePlaywrightCrawlerOptions options) {
        super(options.basic());
        this.adaptiveOptions = options;
        for (String key : List.of(HTTP_ONLY_RUNS, BROWSER_RUNS, MISPREDICTIONS)) {
            statistics().state().extension.putIfAbsent(key, 0L);
        }
        this.predictor = OwnedOrInjected.resolve(options.renderingTypePredictor().orElse(null),
                () -> new RenderingTypePredictor(options.renderingTypeDetectionRatio(), options.basic().id(), scope, Optional.empty(), true));
        this.resultChecker = options.resultChecker().orElse((result, request) -> true);
        this.shouldPropagateError = options.shouldPropagateError().orElse((error, ctx) -> false);
        if (options.resultComparator().isPresent()) {
            this.resultComparator = options.resultComparator().get();
        } else if (options.resultChecker().isPresent()) {
            ResultChecker checker = options.resultChecker().get();
            this.resultComparator = (a, b, request) -> ResultComparison.of(checker.accept(a, request) && checker.accept(b, request));
        } else {
            this.resultComparator = ResultComparator.datasetItems();
        }
        this.staticCrawler = new JsoupCrawler(configureStatic(options));
        this.browserCrawler = new PlaywrightCrawler(configureBrowser(options));
    }

    public static AdaptivePlaywrightCrawlerOptions.Builder optionsBuilder() {
        return AdaptivePlaywrightCrawlerOptions.builder();
    }

    public static Router<AdaptivePlaywrightCrawlingContext> createRouter() {
        return Router.create();
    }

    public AdaptivePlaywrightCrawlerOptions adaptiveOptions() {
        return adaptiveOptions;
    }

    public RenderingTypePredictorApi renderingTypePredictor() {
        return predictor.get();
    }

    public int inFlightRenderingTypeDetectionCount() {
        return activeDetections.size();
    }

    // --- inner crawler configuration ---

    private HttpCrawlerOptions<JsoupCrawlingContext> configureStatic(AdaptivePlaywrightCrawlerOptions o) {
        HttpCrawlerOptions.Builder<JsoupCrawlingContext> b = JsoupCrawler.optionsBuilder().scope(scope).httpClient(httpClient)
                .statusMessageLoggingInterval(Duration.ofHours(1));
        b.basic().statistics(new Statistics(Statistics.Options.builder().persistenceOptions(PersistenceOptions.disabled()).build(), scope));
        copyBasic(o.basic(), b.basic());
        o.navigationTimeout().ifPresent(b::navigationTimeout);
        o.basic().extendContext().ifPresent(b::extendContext);
        for (AdaptiveHook hook : o.preNavigationHooks()) {
            b.preNavigationHook(ctx -> hook.run(new StaticHookContext(ctx)));
        }
        for (AdaptiveHook hook : o.postNavigationHooks()) {
            b.postNavigationHook(ctx -> hook.run(new StaticHookContext(ctx)));
        }
        return b.build();
    }

    private PlaywrightCrawlerOptions configureBrowser(AdaptivePlaywrightCrawlerOptions o) {
        PlaywrightCrawlerOptions.Builder b = PlaywrightCrawler.optionsBuilder().launchContext(o.launchContext());
        b.basic().scope(scope).httpClient(httpClient).statusMessageLoggingInterval(Duration.ofHours(1))
                .statistics(new Statistics(Statistics.Options.builder().persistenceOptions(PersistenceOptions.disabled()).build(), scope));
        copyBasic(o.basic(), b.basic());
        o.navigationTimeout().ifPresent(b::navigationTimeout);
        o.headless().ifPresent(b::headless);
        o.browserPool().ifPresent(b::browserPool);
        o.basic().extendContext().ifPresent(b::extendContext);
        for (AdaptiveHook hook : o.preNavigationHooks()) {
            b.preNavigationHook(ctx -> hook.run(new BrowserHookContext(ctx)));
        }
        for (AdaptiveHook hook : o.postNavigationHooks()) {
            b.postNavigationHook(ctx -> hook.run(new BrowserHookContext(ctx)));
        }
        return b.build();
    }

    private static void copyBasic(BasicCrawlerOptions<?> from, BasicCrawlerOptions.Builder<?> to) {
        to.blockedStatusCodes(from.blockedStatusCodes()).retryOnBlocked(from.retryOnBlocked())
                .ignoreHttpErrorStatusCodes(from.ignoreHttpErrorStatusCodes()).additionalHttpErrorStatusCodes(from.additionalHttpErrorStatusCodes())
                .requestHandlerTimeout(from.requestHandlerTimeout()).timeoutPolicy(from.timeoutPolicy());
        from.sessionPool().ifPresent(to::sessionPool);
        from.proxyConfiguration().ifPresent(to::proxyConfiguration);
    }

    // --- pipelines ---

    @Override
    protected ContextPipeline<CrawlingContext, AdaptivePlaywrightCrawlingContext> buildContextPipeline() {
        return ContextPipeline.<CrawlingContext>create().compose((base, cleanups) -> new OuterAdaptiveContext(base));
    }

    private ContextPipeline<CrawlingContext, AdaptivePlaywrightCrawlingContext> staticPipeline() {
        ContextPipeline<CrawlingContext, AdaptivePlaywrightCrawlingContext> p = staticPipeline;
        if (p == null) {
            p = staticCrawler.contextPipeline().compose((JsoupCrawlingContext ctx, CleanupRegistrar c) -> new StaticAdaptiveContext(ctx));
            staticPipeline = p;
        }
        return p;
    }

    private ContextPipeline<CrawlingContext, AdaptivePlaywrightCrawlingContext> browserPipeline() {
        ContextPipeline<CrawlingContext, AdaptivePlaywrightCrawlingContext> p = browserPipeline;
        if (p == null) {
            p = browserCrawler.contextPipeline().compose((PlaywrightCrawlingContext ctx, CleanupRegistrar c) -> new BrowserAdaptiveContext(ctx));
            browserPipeline = p;
        }
        return p;
    }

    @Override
    protected void init() {
        shutDown = false;
        if (predictor.isOwned()) {
            predictor.get().initialize();
        }
        super.init();
    }

    // --- the adaptive request handler ---

    private record AttemptRun(boolean ok, Throwable error, Attempt attempt, AttemptResultView view, RequestSnapshot requestBefore,
                              MutationJournal stateJournal, BufferedLogger logs) {
    }

    @Override
    protected void runRequestHandler(AdaptivePlaywrightCrawlingContext outerCtx) throws Exception {
        OuterAdaptiveContext outer = DelegatingCrawlingContext.find(outerCtx, OuterAdaptiveContext.class)
                .orElseThrow(() -> new IllegalStateException("adaptive context missing"));
        Request request = outerCtx.request();
        RenderingTypePrediction prediction = predictor.get().predict(request);
        boolean detect = !shutDown && ThreadLocalRandom.current().nextDouble() < prediction.detectionProbabilityRecommendation();
        if (!detect) {
            outerCtx.log().debug("Predicted rendering type {} for {}", prediction.renderingType().value(), request.url());
        }
        List<Attempt> attempts = new ArrayList<>();
        Supplier<Attempt> startAttempt = () -> {
            Attempt a = new Attempt(new DefaultStorageTransaction(scope, adaptiveOptions.attemptWritePolicy(), internalTimeout()), scope);
            attempts.add(a);
            return a;
        };
        try {
            boolean resultCheckerRejectedHttpResult = false;
            if (prediction.renderingType() == RenderingType.STATIC && !detect) {
                outerCtx.log().debug("Running HTTP-only request handler for {}", request.url());
                bump(HTTP_ONLY_RUNS);
                Attempt httpAttempt = startAttempt.get();
                AttemptRun plainHttpRun = crawlOne(RenderingType.STATIC, outerCtx, outer, outerCtx::useState, httpAttempt, request);
                if (plainHttpRun.ok() && resultChecker.accept(plainHttpRun.view(), request)) {
                    outerCtx.log().debug("HTTP-only request handler succeeded for {}", request.url());
                    plainHttpRun.logs().replay();
                    keepModifications(plainHttpRun);
                    plainHttpRun.attempt().transaction().commit();
                    return;
                }
                if (!plainHttpRun.ok()) {
                    Throwable actual = unwrap(plainHttpRun.error());
                    if (actual instanceof ContextPipelineInterruptedException || shouldPropagateError.test(actual, outerCtx)) {
                        keepModifications(plainHttpRun);
                        httpAttempt.exposeToErrorHandlers(outerCtx);
                        httpAttempt.innerContext().ifPresent(outer::attach);
                        throw asException(actual);
                    }
                    outerCtx.log().error("HTTP-only request handler failed for {}", request.url(), actual);
                    httpAttempt.release();
                } else {
                    outerCtx.log().warn("HTTP-only request handler returned a suspicious result for {}", request.url());
                    bump(MISPREDICTIONS);
                    resultCheckerRejectedHttpResult = true;
                }
                discardModifications(plainHttpRun, outerCtx);
            }
            outerCtx.log().debug("Running browser request handler for {}", request.url());
            bump(BROWSER_RUNS);
            Attempt browserAttempt = startAttempt.get();
            AttemptRun browserRun = crawlOne(RenderingType.CLIENT_ONLY, outerCtx, outer, outerCtx::useState, browserAttempt, request);
            if (!browserRun.ok()) {
                keepModifications(browserRun);
                browserAttempt.exposeToErrorHandlers(outerCtx);
                browserAttempt.innerContext().ifPresent(outer::attach);
                throw asException(unwrap(browserRun.error()));
            }
            try {
                browserRun.logs().replay();
                browserRun.attempt().transaction().commit();
            } finally {
                keepModifications(browserRun);
            }
            if (resultCheckerRejectedHttpResult && !shutDown) {
                storeRenderingType(request, RenderingType.CLIENT_ONLY);
            }
            if (detect) {
                CompletableFuture<Void> detection = new CompletableFuture<>();
                activeDetections.add(detection);
                try {
                    outerCtx.log().debug("Detecting rendering type for {}", request.url());
                    java.util.concurrent.atomic.AtomicReference<Map<String, Object>> stateCopy = new java.util.concurrent.atomic.AtomicReference<>();
                    Request requestCopy = browserRun.requestBefore().toRequest(request);
                    AttemptRun plainHttpRun = crawlOne(RenderingType.STATIC, outerCtx, outer, defaultValue -> {
                        if (stateCopy.get() == null) {
                            stateCopy.set(browserRun.stateJournal().undoOnto(RequestSnapshot.deepCopy(outerCtx.useState(defaultValue))));
                        }
                        return stateCopy.get();
                    }, startAttempt.get(), requestCopy);
                    RenderingType detected;
                    if (!plainHttpRun.ok()) {
                        detected = RenderingType.CLIENT_ONLY;
                    } else {
                        ResultComparison comparison = resultComparator.compare(plainHttpRun.view(), browserRun.view(), request);
                        detected = switch (comparison) {
                            case EQUAL -> RenderingType.STATIC;
                            case DIFFERENT -> RenderingType.CLIENT_ONLY;
                            case INCONCLUSIVE -> null;
                        };
                    }
                    outerCtx.log().debug("Detected rendering type {} for {}", detected == null ? "inconclusive" : detected.value(), request.url());
                    if (detected != null) {
                        storeRenderingType(request, detected);
                    }
                    detection.complete(null);
                } catch (RuntimeException e) {
                    detection.completeExceptionally(e);
                    throw e;
                } finally {
                    activeDetections.remove(detection);
                }
            }
        } finally {
            for (Attempt a : attempts) {
                try {
                    a.settle();
                } catch (RuntimeException e) {
                    log.debug("Settling an attempt failed: {}", e.toString());
                }
            }
        }
    }

    private AttemptRun crawlOne(RenderingType type, AdaptivePlaywrightCrawlingContext outerCtx, OuterAdaptiveContext outer,
                                java.util.function.Function<Supplier<Map<String, Object>>, Map<String, Object>> useState, Attempt attempt, Request request) {
        RequestSnapshot before = RequestSnapshot.of(request);
        MutationJournal stateJournal = new MutationJournal();
        BufferedLogger logs = new BufferedLogger(outerCtx.log());
        java.util.concurrent.atomic.AtomicReference<Map<String, Object>> tracked = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.function.Function<Supplier<Map<String, Object>>, Map<String, Object>> trackedState = defaultValue -> {
            Map<String, Object> t = tracked.get();
            if (t == null) {
                t = stateJournal.track(useState.apply(defaultValue));
                tracked.set(t);
            }
            return t;
        };
        ContextPipeline<CrawlingContext, AdaptivePlaywrightCrawlingContext> inner = type == RenderingType.STATIC ? staticPipeline() : browserPipeline();
        ContextPipeline<CrawlingContext, CrawlingContext> bound = ContextPipeline.<CrawlingContext>create()
                .compose((CrawlingContext base, CleanupRegistrar cleanups) -> (CrawlingContext) new AttemptBoundContext(base, request, trackedState, logs, cleanups));
        ContextPipeline<CrawlingContext, AdaptivePlaywrightCrawlingContext> pipeline = bound.chain(inner);
        Duration timeout = router().getTimeout(request.label()).orElse(options().requestHandlerTimeout());
        try {
            taskRunner().run(TimeBudget.of(timeout), CancellationToken.create(), "Request handler timed out", () -> {
                attempt.run(pipeline, outerCtx, ctx -> {
                    AdaptivePlaywrightCrawlingContext adaptive = (AdaptivePlaywrightCrawlingContext) ctx;
                    attempt.captureInnerContext(adaptive);
                    if (attempt.failed()) {
                        return;
                    }
                    if (adaptive instanceof BrowserAdaptiveContext b) {
                        RequestTimeouts t = timeoutsOf(outerCtx);
                        b.inner().lease().runVoid(() -> {
                            b.inner().lease().controller().plugin().pageOps().setDefaultTimeout(b.inner().page(), t.handler().remainingOr(timeout));
                            requestHandler().handle(adaptive);
                        });
                    } else {
                        requestHandler().handle(adaptive);
                    }
                });
                return null;
            });
            return new AttemptRun(true, null, attempt, AttemptResultView.of(attempt.transaction()), before, stateJournal, logs);
        } catch (Exception | Error error) {
            attempt.fail(error);
            return new AttemptRun(false, error, attempt, AttemptResultView.of(attempt.transaction()), before, stateJournal, logs);
        }
    }

    private void keepModifications(AttemptRun run) {
        run.stateJournal().close();
    }

    private void discardModifications(AttemptRun run, CrawlingContext ctx) {
        run.requestBefore().restoreOnto(ctx.request());
        run.stateJournal().revert(key -> ctx.log().debug("Crawler state '{}' was changed concurrently; keeping the newer value", key));
        run.logs().discard();
    }

    private void storeRenderingType(Request request, RenderingType type) {
        try {
            predictor.get().storeResult(request, type);
        } catch (RuntimeException e) {
            log.error("Failed to store the rendering type detection result for {}", request.url(), e);
        }
    }

    private void bump(String key) {
        statistics().state().extension.merge(key, 1L, (a, b) -> ((Number) a).longValue() + ((Number) b).longValue());
    }

    private static Throwable unwrap(Throwable t) {
        if ((t instanceof RequestHandlerException || t instanceof ContextPipelineInitializationException) && t.getCause() != null) {
            return unwrap(t.getCause());
        }
        return t;
    }

    private static Exception asException(Throwable t) {
        if (t instanceof Exception e) {
            return e;
        }
        if (t instanceof Error err) {
            throw err;
        }
        return new RuntimeException(t);
    }

    /** Waits for in-flight detections (bounded by {@code timeout}, default the internal timeout). */
    public void drainRenderingDetections(Optional<Duration> timeout) {
        Duration limit = timeout.orElse(internalTimeout());
        long deadline = System.nanoTime() + limit.toNanos();
        while (!activeDetections.isEmpty()) {
            List<CompletableFuture<?>> pending = new ArrayList<>(activeDetections);
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                log.warn("Timed out after {} seconds waiting for {} rendering type detection(s) to settle - their results may be lost.",
                        limit.toSeconds(), activeDetections.size());
                return;
            }
            try {
                CompletableFuture.allOf(pending.toArray(CompletableFuture[]::new)).get(remaining, TimeUnit.NANOSECONDS);
            } catch (Exception ignored) {
                // settled exceptionally or timed out; loop re-checks
            }
        }
    }

    @Override
    public void teardown() {
        shutDown = true;
        drainRenderingDetections(Optional.empty());
        super.teardown();
        if (predictor.isOwned()) {
            predictor.get().teardown();
        }
        browserCrawler.teardown();
    }

    @Override
    public void destroy() {
        super.destroy();
        staticCrawler.destroy();
        browserCrawler.destroy();
    }

    // --- enqueueLinks shared by both adapters ---

    private AddRequestsBatchedResult enqueueLinks(CrawlingContext ctx, List<String> urls, EnqueueUrlsOptions options) {
        String baseUrl = BaseUrlResolver.resolve(options.strategy(), options.baseUrl(), ctx.request().url(), ctx.request().loadedUrl());
        EnqueueUrlsOptions effective = options.toBuilder().baseUrl(baseUrl).strategy(options.strategy().orElse(EnqueueStrategy.SAME_HOSTNAME)).build();
        return ctx.addRequests(urls.stream().map(RequestSource::of).toList(), effective);
    }

    // --- contexts ---

    /** The context the base pipeline produces; members come alive only inside attempts (or after a failed attempt is attached). */
    final class OuterAdaptiveContext extends DelegatingCrawlingContext implements AdaptivePlaywrightCrawlingContext {
        private volatile AdaptivePlaywrightCrawlingContext attached;

        OuterAdaptiveContext(CrawlingContext base) {
            super(base);
        }

        void attach(CrawlingContext inner) {
            if (inner instanceof AdaptivePlaywrightCrawlingContext a) {
                attached = a;
            }
        }

        private AdaptivePlaywrightCrawlingContext inner(String member) {
            AdaptivePlaywrightCrawlingContext a = attached;
            if (a == null) {
                throw new IllegalStateException("The `" + member + "` property is not available on the outer context pipeline of AdaptivePlaywrightCrawler"
                        + " - it is provided by the inner (static/browser) pipelines");
            }
            return a;
        }

        @Override public HttpResponse response() { return inner("response").response(); }
        @Override public Page page() { return inner("page").page(); }
        @Override public boolean isBrowserAttempt() { return attached != null && attached.isBrowserAttempt(); }
        @Override public Elements querySelectorAll(String selector, Optional<Duration> timeout) { return inner("querySelectorAll").querySelectorAll(selector, timeout); }
        @Override public Element querySelectorOne(String selector, Optional<Duration> timeout) { return inner("querySelectorOne").querySelectorOne(selector, timeout); }
        @Override public void waitForSelector(String selector, Optional<Duration> timeout) { inner("waitForSelector").waitForSelector(selector, timeout); }
        @Override public Document parseWithJsoup(Optional<String> selector, Optional<Duration> timeout) { return inner("parseWithJsoup").parseWithJsoup(selector, timeout); }
        @Override public List<String> extractLinks(ExtractLinksOptions options) { return inner("extractLinks").extractLinks(options); }
        @Override public AddRequestsBatchedResult enqueueLinks(EnqueueUrlsOptions options) { return inner("enqueueLinks").enqueueLinks(options); }
    }

    /** Overrides request, useState, log, extendTimeout and deferred cleanups for one attempt. */
    static final class AttemptBoundContext extends DelegatingCrawlingContext {
        private final Request request;
        private final java.util.function.Function<Supplier<Map<String, Object>>, Map<String, Object>> state;
        private final Logger log;
        private final CleanupRegistrar cleanups;

        AttemptBoundContext(CrawlingContext base, Request request, java.util.function.Function<Supplier<Map<String, Object>>, Map<String, Object>> state,
                            Logger log, CleanupRegistrar cleanups) {
            super(base);
            this.request = request;
            this.state = state;
            this.log = log;
            this.cleanups = cleanups;
        }

        @Override public Request request() { return request; }
        @Override public Map<String, Object> useState(Supplier<Map<String, Object>> defaultValue) { return state.apply(defaultValue); }
        @Override public Logger log() { return log; }
        @Override public void registerDeferredCleanup(net.taptech.jcrawler.basic.crawler.Cleanup cleanup) {
            cleanups.register(error -> {
                try {
                    cleanup.run(error);
                } catch (Exception e) {
                    log.debug("Error in deferred cleanup", e);
                }
            });
        }
    }

    final class StaticAdaptiveContext extends DelegatingCrawlingContext implements AdaptivePlaywrightCrawlingContext {
        private final JsoupCrawlingContext inner;

        StaticAdaptiveContext(JsoupCrawlingContext inner) {
            super(inner);
            this.inner = inner;
        }

        @Override public HttpResponse response() { return inner.response(); }
        @Override public Page page() { throw new IllegalStateException("Page object was used in HTTP-only request handler"); }
        @Override public boolean isBrowserAttempt() { return false; }
        @Override public Elements querySelectorAll(String selector, Optional<Duration> timeout) { return inner.querySelectorAll(selector, timeout); }
        @Override public Element querySelectorOne(String selector, Optional<Duration> timeout) { return inner.querySelectorOne(selector, timeout); }
        @Override public void waitForSelector(String selector, Optional<Duration> timeout) { inner.waitForSelector(selector, timeout); }
        @Override public Document parseWithJsoup(Optional<String> selector, Optional<Duration> timeout) { return inner.parseWithJsoup(selector.orElse(null), timeout); }
        @Override public List<String> extractLinks(ExtractLinksOptions options) { return inner.extractLinks(options); }
        @Override public AddRequestsBatchedResult enqueueLinks(EnqueueUrlsOptions options) { return AdaptivePlaywrightCrawler.this.enqueueLinks(inner, extractLinks(new ExtractLinksOptions(options.selector(), options.baseUrl())), options); }
    }

    final class BrowserAdaptiveContext extends DelegatingCrawlingContext implements AdaptivePlaywrightCrawlingContext {
        private final PlaywrightCrawlingContext inner;
        private volatile HttpResponse response;

        BrowserAdaptiveContext(PlaywrightCrawlingContext inner) {
            super(inner);
            this.inner = inner;
        }

        PlaywrightCrawlingContext inner() {
            return inner;
        }

        @Override
        public HttpResponse response() {
            HttpResponse r = response;
            if (r == null) {
                if (!inner.hasResponse()) {
                    throw new IllegalStateException("The `response` property is not available (navigation produced no response)");
                }
                Response original = inner.response();
                try {
                    r = inner.lease().run(() -> {
                        HttpHeaders headers = new HttpHeaders();
                        original.headers().forEach(headers::add);
                        byte[] body;
                        try {
                            body = original.body();
                        } catch (RuntimeException e) {
                            body = inner.page().content().getBytes(StandardCharsets.UTF_8);
                        }
                        return new HttpResponse(original.status(), original.statusText(), headers, URI.create(original.url()), new java.io.ByteArrayInputStream(body));
                    });
                } catch (RuntimeException e) {
                    throw e;
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                r.bytes();
                response = r;
            }
            return r;
        }

        @Override public Page page() { return inner.page(); }
        @Override public boolean isBrowserAttempt() { return true; }
        @Override public Elements querySelectorAll(String selector, Optional<Duration> timeout) { return inner.querySelectorAll(selector, timeout); }
        @Override public Element querySelectorOne(String selector, Optional<Duration> timeout) { return inner.querySelectorOne(selector, timeout); }
        @Override public void waitForSelector(String selector, Optional<Duration> timeout) { inner.waitForSelector(selector, timeout); }
        @Override public Document parseWithJsoup(Optional<String> selector, Optional<Duration> timeout) { return inner.parseWithJsoup(selector, timeout); }

        @Override
        public List<String> extractLinks(ExtractLinksOptions options) {
            try {
                inner.waitForSelector(options.selector().orElse("a"), Optional.of(Duration.ofSeconds(5)));
            } catch (RuntimeException e) {
                if (!inner.lease().controller().plugin().pageOps().isNavigationTimeout(e)) {
                    throw e;
                }
            }
            return inner.extractLinks(options);
        }

        @Override public AddRequestsBatchedResult enqueueLinks(EnqueueUrlsOptions options) { return AdaptivePlaywrightCrawler.this.enqueueLinks(inner, extractLinks(new ExtractLinksOptions(options.selector(), options.baseUrl())), options); }
    }

    static final class StaticHookContext extends DelegatingCrawlingContext implements AdaptiveHookContext {
        StaticHookContext(CrawlingContext inner) { super(inner); }
        @Override public Optional<Page> page() { return Optional.empty(); }
        @Override public Optional<NavigationOptions> gotoOptions() { return Optional.empty(); }
    }

    static final class BrowserHookContext extends DelegatingCrawlingContext implements AdaptiveHookContext {
        private final PlaywrightCrawlingContext inner;
        BrowserHookContext(PlaywrightCrawlingContext inner) { super(inner); this.inner = inner; }
        @Override public Optional<Page> page() { return Optional.of(inner.page()); }
        @Override public Optional<NavigationOptions> gotoOptions() {
            try {
                return Optional.of(inner.gotoOptions());
            } catch (IllegalStateException e) {
                return Optional.empty();
            }
        }
    }
}
