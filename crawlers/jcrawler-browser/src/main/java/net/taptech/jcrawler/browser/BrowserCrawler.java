package net.taptech.jcrawler.browser;

import net.taptech.jcrawler.basic.crawler.BasicCrawler;
import net.taptech.jcrawler.basic.crawler.CrawlingContext;
import net.taptech.jcrawler.basic.crawler.DelegatingCrawlingContext;
import net.taptech.jcrawler.basic.crawler.RequestTimeouts;
import net.taptech.jcrawler.basic.errors.ContextPipelineInitializationException;
import net.taptech.jcrawler.basic.errors.RequestHandlerException;
import net.taptech.jcrawler.basic.errors.RequestThrottledException;
import net.taptech.jcrawler.basic.instrumentation.CrawlerInstrumentation;
import net.taptech.jcrawler.basic.pipeline.CleanupRegistrar;
import net.taptech.jcrawler.basic.pipeline.ContextMiddleware;
import net.taptech.jcrawler.basic.pipeline.ContextPipeline;
import net.taptech.jcrawler.browser.pool.BrowserCookies;
import net.taptech.jcrawler.browser.pool.BrowserPool;
import net.taptech.jcrawler.browser.pool.NewPageOptions;
import net.taptech.jcrawler.browser.pool.PageLease;
import net.taptech.jcrawler.browser.pool.PageOps;
import net.taptech.jcrawler.core.OwnedOrInjected;
import net.taptech.jcrawler.core.TimeBudget;
import net.taptech.jcrawler.errors.RequestTimeoutException;
import net.taptech.jcrawler.errors.SessionException;
import net.taptech.jcrawler.errors.SessionRetiredException;
import net.taptech.jcrawler.http.cookies.BrowserCookie;
import net.taptech.jcrawler.http.cookies.Cookie;
import net.taptech.jcrawler.http.cookies.CookieUtils;
import net.taptech.jcrawler.request.Request;
import net.taptech.jcrawler.request.RequestState;
import net.taptech.jcrawler.session.Session;
import net.taptech.jcrawler.utils.Sleep;
import net.taptech.jcrawler.utils.blocked.Blocked;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;

/**
 * Crawls with a real browser: takes a page from the {@link BrowserPool}, injects cookies, navigates, applies the
 * status and blocking checks and runs the handler on the browser's worker thread. Subclasses provide the pool and
 * the navigation ({@link #navigationHandler}).
 *
 * <p>Ported from packages/browser-crawler/src/internals/browser-crawler.ts.
 */
public abstract class BrowserCrawler<P, R, C extends BrowserCrawlingContext<P, R>> extends BasicCrawler<C> {

    private final BrowserCrawlerOptions<P, R, C> browserOptions;
    private volatile OwnedOrInjected<BrowserPool<P>> browserPoolDep;
    private final Object poolLock = new Object();

    protected BrowserCrawler(BrowserCrawlerOptions<P, R, C> options) {
        super(options.basic());
        this.browserOptions = options;
    }

    public BrowserCrawlerOptions<P, R, C> browserOptions() {
        return browserOptions;
    }

    /** The pool: injected through the options or created by {@link #createBrowserPool()} on first use. */
    public BrowserPool<P> browserPool() {
        OwnedOrInjected<BrowserPool<P>> dep = browserPoolDep;
        if (dep == null) {
            synchronized (poolLock) {
                dep = browserPoolDep;
                if (dep == null) {
                    dep = OwnedOrInjected.resolve(browserOptions.browserPool().orElse(null), this::createBrowserPool);
                    browserPoolDep = dep;
                }
            }
        }
        return dep.get();
    }

    private boolean ownsBrowserPool() {
        OwnedOrInjected<BrowserPool<P>> dep = browserPoolDep;
        return dep != null && dep.isOwned();
    }

    /** Creates the owned pool (library-specific). */
    protected abstract BrowserPool<P> createBrowserPool();

    /** Navigates the page; returns the main-frame response when the library produces one. Runs on the worker thread. */
    protected abstract Optional<R> navigationHandler(C context, NavigationOptions gotoOptions) throws Exception;

    @SuppressWarnings("unchecked")
    protected PageOps<P, R> pageOps() {
        return (PageOps<P, R>) browserPool().pageOps();
    }

    protected boolean ignoreShadowRoots() {
        return browserOptions.ignoreShadowRoots();
    }

    protected boolean ignoreIframes() {
        return browserOptions.ignoreIframes();
    }

    @Override
    protected Duration getNavigationTimeout() {
        return browserOptions.navigationTimeout();
    }

    // --- pipeline ---

    @Override
    @SuppressWarnings("unchecked")
    protected ContextPipeline<CrawlingContext, C> buildContextPipeline() {
        return (ContextPipeline<CrawlingContext, C>) (ContextPipeline<?, ?>) buildBrowserPipeline();
    }

    /** preparePage, prepareNavigation, pre-hooks, navigate, post-hooks, finalize, block check, state restore. */
    protected ContextPipeline<CrawlingContext, DefaultBrowserCrawlingContext<P, R>> buildBrowserPipeline() {
        ContextPipeline<CrawlingContext, DefaultBrowserCrawlingContext<P, R>> pipeline = ContextPipeline.<CrawlingContext>create()
                .compose(this::preparePage)
                .compose(this::prepareNavigation);
        for (BrowserHook<? super C> hook : browserOptions.preNavigationHooks()) {
            pipeline = pipeline.compose(windowGuard(ctx -> runHook(hook, ctx)));
        }
        pipeline = pipeline.compose(skipGuard(this::navigate));
        for (BrowserHook<? super C> hook : browserOptions.postNavigationHooks()) {
            pipeline = pipeline.compose(windowGuard(ctx -> runHook(hook, ctx)));
        }
        return pipeline.compose(skipGuard(this::finalizeNavigation))
                .compose(this::handleBlockedRequestByContent)
                .compose((ctx, cleanups) -> {
                    ctx.request().setState(RequestState.REQUEST_HANDLER);
                    return ctx;
                });
    }

    @SuppressWarnings("unchecked")
    private void runHook(BrowserHook<? super C> hook, DefaultBrowserCrawlingContext<P, R> ctx) throws Exception {
        ((BrowserHook<BrowserCrawlingContext<P, R>>) hook).run(ctx);
    }

    /** Creates the browser context; subclasses may return a richer subclass. */
    protected DefaultBrowserCrawlingContext<P, R> createBrowserContext(CrawlingContext base, PageLease<P> lease) {
        return new DefaultBrowserCrawlingContext<>(base, lease, pageOps());
    }

    private interface Step<P, R> {
        void run(DefaultBrowserCrawlingContext<P, R> ctx) throws Exception;
    }

    private ContextMiddleware<DefaultBrowserCrawlingContext<P, R>, DefaultBrowserCrawlingContext<P, R>> skipGuard(Step<P, R> step) {
        return (ctx, cleanups) -> {
            if (!ctx.request().skipNavigation()) {
                step.run(ctx);
            }
            return ctx;
        };
    }

    /** Runs a step on the worker thread inside the remaining navigation window. */
    private ContextMiddleware<DefaultBrowserCrawlingContext<P, R>, DefaultBrowserCrawlingContext<P, R>> windowGuard(Step<P, R> step) {
        return skipGuard(ctx -> runInNavigationWindow(ctx, () -> {
            ctx.lease().runVoid(() -> step.run(ctx));
            return null;
        }));
    }

    private String navigationTimedOutMessage() {
        return "Navigation timed out after " + browserOptions.navigationTimeout().toSeconds() + " seconds.";
    }

    private <T> T runInNavigationWindow(CrawlingContext ctx, Callable<T> body) {
        RequestTimeouts timeouts = timeoutsOf(ctx);
        TimeBudget window = timeouts.navigation(browserOptions.navigationTimeout());
        if (window.expired()) {
            throw new RequestTimeoutException(navigationTimedOutMessage());
        }
        return taskRunner().run(window, timeouts.cancel(), navigationTimedOutMessage(), body);
    }

    private DefaultBrowserCrawlingContext<P, R> preparePage(CrawlingContext base, CleanupRegistrar cleanups) throws Exception {
        PageLease<P> lease = browserPool().newPage(NewPageOptions.forSession(base.id(), base.session()));
        base.checkCancelled();
        // Runs once the request is settled (after the handler, commit and markHandled); a session error retires the browser.
        cleanups.register(failure -> {
            Throwable cause = failure.orElse(null);
            if ((cause instanceof RequestHandlerException || cause instanceof ContextPipelineInitializationException) && cause.getCause() != null) {
                cause = cause.getCause();
            }
            Session session = base.session();
            Optional<Throwable> closeReason;
            if (cause instanceof SessionException) {
                closeReason = Optional.of(cause);
            } else if (session.isBlocked()) {
                closeReason = Optional.of(new SessionException("Session is blocked"));
            } else if (session.isUsable()) {
                closeReason = Optional.empty();
            } else {
                closeReason = Optional.of(new SessionRetiredException("Session retired"));
            }
            try {
                lease.close(closeReason);
            } catch (RuntimeException closeError) {
                log.debug("Error while closing page", closeError);
            }
        });
        return createBrowserContext(base, lease);
    }

    private DefaultBrowserCrawlingContext<P, R> prepareNavigation(DefaultBrowserCrawlingContext<P, R> ctx, CleanupRegistrar cleanups) {
        if (ctx.request().skipNavigation()) {
            return ctx;
        }
        ctx.request().setState(RequestState.BEFORE_NAV);
        ctx.setGotoOptions(new NavigationOptions(browserOptions.navigationTimeout()));
        ctx.lease().controller().launchContext().extras().put("cookiesBeforeHooks:" + ctx.id(), getCookieHeaderFromRequest(ctx.request()));
        return ctx;
    }

    @SuppressWarnings("unchecked")
    private void navigate(DefaultBrowserCrawlingContext<P, R> ctx) throws Exception {
        ctx.checkCancelled();
        NavigationOptions gotoOptions = ctx.gotoOptions();
        RequestTimeouts timeouts = timeoutsOf(ctx);
        TimeBudget window = timeouts.navigation(browserOptions.navigationTimeout());
        if (window.expired()) {
            throw new RequestTimeoutException(navigationTimedOutMessage());
        }
        if (gotoOptions.timeout().equals(browserOptions.navigationTimeout())) {
            gotoOptions.timeout(window.remaining());
        }
        Object before = ctx.lease().controller().launchContext().extras().remove("cookiesBeforeHooks:" + ctx.id());
        String cookiesBeforeHooks = before == null ? "" : before.toString();
        String cookiesAfterHooks = getCookieHeaderFromRequest(ctx.request());
        applyCookies(ctx, cookiesBeforeHooks, cookiesAfterHooks);
        Optional<R> response;
        CrawlerInstrumentation.Span span = instrumentation.startNavigation(ctx.request());
        try {
            response = runInNavigationWindow(ctx, () -> ctx.lease().run(() -> navigationHandler((C) ctx, gotoOptions)));
        } catch (Exception error) {
            span.error(error);
            handleNavigationTimeout(ctx, error);
            ctx.request().setState(RequestState.ERROR);
            if (isProxyError(error)) {
                throw new SessionException(getMessageFromError(error, false));
            }
            throw error;
        } finally {
            span.close();
        }
        ctx.checkCancelled();
        ctx.request().setState(RequestState.AFTER_NAV);
        response.ifPresent(ctx::setResponse);
    }

    private void handleNavigationTimeout(DefaultBrowserCrawlingContext<P, R> ctx, Exception error) {
        try {
            ctx.lease().runVoid(() -> pageOps().stopLoading(ctx.page()));
        } catch (Exception ignored) {
            // best effort
        }
        if (error instanceof RequestTimeoutException || pageOps().isNavigationTimeout(error)) {
            ctx.session().markBad();
            throw new RequestTimeoutException(navigationTimedOutMessage(), error);
        }
    }

    private void finalizeNavigation(DefaultBrowserCrawlingContext<P, R> ctx) throws Exception {
        ctx.checkCancelled();
        processResponse(ctx);
        ctx.checkCancelled();
        persistCookiesFromPage(ctx);
    }

    private void processResponse(DefaultBrowserCrawlingContext<P, R> ctx) throws Exception {
        Request request = ctx.request();
        if (ctx.hasResponse()) {
            R response = ctx.response();
            int status = pageOps().status(response);
            statistics().registerStatusCode(status);
            if (status == 429) {
                Optional<String> retryAfter = pageOps().header(response, "retry-after");
                if (recordDomainRateLimit(request.url(), retryAfter)) {
                    throw new RequestThrottledException(request.url() + " responded with 429.");
                }
            }
            if (isErrorStatusCode(status)) {
                if (options().additionalHttpErrorStatusCodes().contains(status)) {
                    throw new IllegalStateException(status + " - Error status code was set by user.");
                }
                throw new IllegalStateException(status + " - Internal Server Error");
            }
            throwOnBlockedRequest(status);
        }
        String loaded = ctx.lease().run(() -> pageOps().url(ctx.page()));
        request.setLoadedUrl(loaded);
    }

    private void persistCookiesFromPage(DefaultBrowserCrawlingContext<P, R> ctx) {
        if (!browserOptions.saveResponseCookies()) {
            return;
        }
        try {
            BrowserCookies state = browserPool().extractPageState(ctx.lease());
            String url = Optional.ofNullable(ctx.lease().run(() -> pageOps().url(ctx.page()))).filter(u -> !u.isBlank())
                    .orElseGet(() -> ctx.request().loadedUrl().orElse(ctx.request().url()));
            URI uri = URI.create(url);
            for (BrowserCookie bc : state.cookies()) {
                try {
                    Cookie cookie = CookieUtils.fromBrowserCookie(bc, Optional.empty());
                    ctx.session().cookieJar().setCookie(cookie, uri);
                } catch (RuntimeException e) {
                    log.debug("Could not set cookie: {}", e.getMessage());
                }
            }
        } catch (Exception e) {
            log.debug("Could not persist cookies from page: {}", e.toString());
        }
    }

    private void applyCookies(DefaultBrowserCrawlingContext<P, R> ctx, String preHooksCookies, String postHooksCookies) throws Exception {
        Session session = ctx.session();
        URI url = URI.create(ctx.request().url());
        List<BrowserCookie> cookies = new ArrayList<>();
        for (Cookie c : session.cookieJar().getCookies(url)) {
            cookies.add(CookieUtils.toBrowserCookie(c));
        }
        for (String header : List.of(preHooksCookies, postHooksCookies)) {
            if (header.isBlank()) {
                continue;
            }
            for (Cookie c : CookieUtils.cookieStringToCookies(header)) {
                BrowserCookie bc = CookieUtils.toBrowserCookie(c);
                if (bc.domain().isEmpty()) {
                    bc = new BrowserCookie(bc.name(), bc.value(), Optional.of(url.getHost()), Optional.of("/"), bc.expires(), bc.httpOnly(),
                            bc.secure() || "https".equalsIgnoreCase(url.getScheme()) && false, bc.sameSite());
                }
                cookies.add(bc);
            }
        }
        if (!cookies.isEmpty()) {
            browserPool().injectPageState(ctx.lease(), new BrowserCookies(cookies));
        }
    }

    // --- blocking ---

    private DefaultBrowserCrawlingContext<P, R> handleBlockedRequestByContent(DefaultBrowserCrawlingContext<P, R> ctx, CleanupRegistrar cleanups) throws Exception {
        if (!options().retryOnBlocked() || ctx.request().skipNavigation()) {
            return ctx;
        }
        Optional<String> challenge = detectSelfResolvingChallenge(ctx);
        if (challenge.isPresent()) {
            Sleep.duration(Duration.ofSeconds(5));
            List<String> found = containsSelectors(ctx, Blocked.RETRY_CSS_SELECTORS);
            if (!found.isEmpty()) {
                throw new SessionException(challenge.get() + " challenge failed, found selectors: " + String.join(", ", found));
            }
            return ctx;
        }
        Optional<String> blocked = isRequestBlocked(ctx);
        if (blocked.isPresent()) {
            throw new SessionException(blocked.get());
        }
        return ctx;
    }

    private List<String> containsSelectors(DefaultBrowserCrawlingContext<P, R> ctx, List<String> selectors) throws Exception {
        try {
            return ctx.lease().run(() -> pageOps().foundSelectors(ctx.page(), selectors));
        } catch (Exception first) {
            Sleep.duration(Duration.ofSeconds(1));
            return ctx.lease().run(() -> pageOps().foundSelectors(ctx.page(), selectors));
        }
    }

    private Optional<String> detectSelfResolvingChallenge(DefaultBrowserCrawlingContext<P, R> ctx) throws Exception {
        if (!ctx.hasResponse()) {
            return Optional.empty();
        }
        int status = pageOps().status(ctx.response());
        if (status == 403 && !containsSelectors(ctx, Blocked.CLOUDFLARE_RETRY_CSS_SELECTORS).isEmpty()) {
            return Optional.of("Cloudflare");
        }
        if (status == 202 && !containsSelectors(ctx, Blocked.AWS_WAF_RETRY_CSS_SELECTORS).isEmpty()) {
            return Optional.of("AWS WAF");
        }
        return Optional.empty();
    }

    private Optional<String> isRequestBlocked(DefaultBrowserCrawlingContext<P, R> ctx) throws Exception {
        List<String> found = containsSelectors(ctx, Blocked.RETRY_CSS_SELECTORS);
        if (!found.isEmpty()) {
            return Optional.of("Found selectors: " + String.join(", ", found));
        }
        int status = ctx.hasResponse() ? pageOps().status(ctx.response()) : 0;
        if (options().blockedStatusCodes().contains(status)) {
            return Optional.of("Received blocked status code: " + status);
        }
        return Optional.empty();
    }

    // --- handler on the worker thread ---

    @Override
    protected void runRequestHandler(C context) throws Exception {
        RequestTimeouts t = timeoutsOf(context);
        PageLease<P> lease = context.lease();
        try {
            taskRunner().run(t.handler(), t.cancel(), "requestHandler timed out after " + t.handler().remaining().toSeconds() + " seconds ("
                    + context.request().id().orElse("?") + ").", () -> {
                lease.runVoid(() -> {
                    pageOps().setDefaultTimeout(context.page(), t.handler().remainingOr(browserOptions.navigationTimeout()));
                    requestHandler().handle(context);
                });
                return null;
            });
        } catch (RequestTimeoutException e) {
            lease.cancel();
            throw e;
        } finally {
            if (!context.request().skipNavigation()) {
                DelegatingCrawlingContext.find(context, DefaultBrowserCrawlingContext.class).ifPresent(c -> {
                    @SuppressWarnings("unchecked")
                    DefaultBrowserCrawlingContext<P, R> typed = (DefaultBrowserCrawlingContext<P, R>) c;
                    persistCookiesFromPage(typed);
                });
            }
        }
    }

    @Override
    public void teardown() {
        if (ownsBrowserPool()) {
            try {
                browserPool().releaseAllBrowsers();
            } catch (RuntimeException e) {
                log.warn("Releasing browsers failed: {}", e.toString());
            }
        }
        super.teardown();
    }

    @Override
    public void destroy() {
        super.destroy();
        if (ownsBrowserPool()) {
            browserPool().destroy();
        }
    }
}
