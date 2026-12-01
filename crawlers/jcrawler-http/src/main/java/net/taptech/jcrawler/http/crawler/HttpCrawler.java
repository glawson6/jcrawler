package net.taptech.jcrawler.http.crawler;

import net.taptech.jcrawler.basic.autoscaling.ConcurrencySystem;
import net.taptech.jcrawler.basic.autoscaling.LoadSignalsOptions;
import net.taptech.jcrawler.basic.autoscaling.SchedulerLagLoadSignal;
import net.taptech.jcrawler.basic.crawler.BasicCrawler;
import net.taptech.jcrawler.basic.crawler.CrawlingContext;
import net.taptech.jcrawler.basic.crawler.DelegatingCrawlingContext;
import net.taptech.jcrawler.basic.crawler.PendingContext;
import net.taptech.jcrawler.basic.crawler.RequestTimeouts;
import net.taptech.jcrawler.basic.errors.RequestThrottledException;
import net.taptech.jcrawler.basic.instrumentation.CrawlerInstrumentation;
import net.taptech.jcrawler.basic.pipeline.CleanupRegistrar;
import net.taptech.jcrawler.basic.pipeline.ContextMiddleware;
import net.taptech.jcrawler.basic.pipeline.ContextPipeline;
import net.taptech.jcrawler.basic.statistics.ErrorSnapshotter;
import net.taptech.jcrawler.basic.statistics.Statistics;
import net.taptech.jcrawler.core.Json;
import net.taptech.jcrawler.core.TimeBudget;
import net.taptech.jcrawler.errors.RequestTimeoutException;
import net.taptech.jcrawler.errors.SessionException;
import net.taptech.jcrawler.http.HttpHeaders;
import net.taptech.jcrawler.http.HttpRequestSpec;
import net.taptech.jcrawler.http.HttpResponse;
import net.taptech.jcrawler.http.RedirectMode;
import net.taptech.jcrawler.http.SendOptions;
import net.taptech.jcrawler.http.client.Charsets;
import net.taptech.jcrawler.http.client.ContentType;
import net.taptech.jcrawler.http.client.ContentTypes;
import net.taptech.jcrawler.http.cookies.Cookie;
import net.taptech.jcrawler.http.cookies.CookieJar;
import net.taptech.jcrawler.http.cookies.CookieUtils;
import net.taptech.jcrawler.proxy.ProxyInfo;
import net.taptech.jcrawler.request.HttpMethod;
import net.taptech.jcrawler.request.Request;
import net.taptech.jcrawler.request.RequestState;
import net.taptech.jcrawler.session.Session;
import net.taptech.jcrawler.storage.KeyValueStore;
import net.taptech.jcrawler.storage.StorageIdentifier;
import net.taptech.jcrawler.utils.blocked.Blocked;
import org.jsoup.nodes.Document;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.Charset;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;

/**
 * Crawls pages over plain HTTP: sends the request with the configured {@code HttpClient}, applies the MIME, status
 * and blocking checks, decodes the body and hands an {@link HttpCrawlingContext} to the handler.
 *
 * <p>Ported from packages/http-crawler/src/internals/http-crawler.ts.
 */
public class HttpCrawler<C extends HttpCrawlingContext> extends BasicCrawler<C> {

    private final HttpCrawlerOptions<C> httpOptions;
    private final Set<String> supportedMimeTypes;

    public static HttpCrawler<HttpCrawlingContext> create(HttpCrawlerOptions<HttpCrawlingContext> options) {
        return new HttpCrawler<>(options);
    }

    protected HttpCrawler(HttpCrawlerOptions<C> options) {
        super(options.basic());
        this.httpOptions = options;
        this.supportedMimeTypes = options.supportedMimeTypes();
        if (options.suggestResponseEncoding().isPresent() && options.forceResponseEncoding().isPresent()) {
            log.warn("Both forceResponseEncoding and suggestResponseEncoding options are set. Using forceResponseEncoding.");
        }
    }

    public HttpCrawlerOptions<C> httpOptions() {
        return httpOptions;
    }

    @Override
    protected Duration getNavigationTimeout() {
        return httpOptions.navigationTimeout();
    }

    /** HTTP-optimized defaults: start at 10 and sample scheduler lag less aggressively. */
    @Override
    protected void customizeConcurrencySystem(ConcurrencySystem.Options.Builder builder) {
        builder.desiredConcurrency(10)
                .loadSignals(LoadSignalsOptions.builder().schedulerLag(SchedulerLagLoadSignal.Options.httpOptimized()).build());
    }

    // --- pipeline ---

    @Override
    @SuppressWarnings("unchecked")
    protected ContextPipeline<CrawlingContext, C> buildContextPipeline() {
        return (ContextPipeline<CrawlingContext, C>) (ContextPipeline<?, ?>) buildHttpPipeline();
    }

    /** The HTTP part of the pipeline: prepare, pre-hooks, request, post-hooks, decode, block check. */
    protected ContextPipeline<CrawlingContext, HttpCrawlingContext> buildHttpPipeline() {
        ContextPipeline<CrawlingContext, DefaultHttpCrawlingContext> pipeline = ContextPipeline.<CrawlingContext>create()
                .compose(this::prepareHttpRequest);
        for (NavigationHook<? super C> hook : httpOptions.preNavigationHooks()) {
            pipeline = pipeline.compose(windowGuard(ctx -> runHook(hook, ctx)));
        }
        pipeline = pipeline.compose(skipGuard(this::makeHttpRequest));
        pipeline = pipeline.compose(skipGuard(this::abortDownloadOfBody));
        for (NavigationHook<? super C> hook : httpOptions.postNavigationHooks()) {
            pipeline = pipeline.compose(windowGuard(ctx -> runHook(hook, ctx)));
        }
        return pipeline.compose(this::processHttpResponse)
                .compose(this::handleBlockedRequestByContent);
    }

    @SuppressWarnings("unchecked")
    private void runHook(NavigationHook<? super C> hook, DefaultHttpCrawlingContext ctx) throws Exception {
        ((NavigationHook<HttpCrawlingContext>) hook).run(ctx);
    }

    /** Creates the HTTP context wrapping the base one; subclasses may return a richer subclass. */
    protected DefaultHttpCrawlingContext createHttpContext(CrawlingContext base) {
        return new DefaultHttpCrawlingContext(base);
    }

    private interface Step {
        void run(DefaultHttpCrawlingContext ctx) throws Exception;
    }

    private ContextMiddleware<DefaultHttpCrawlingContext, DefaultHttpCrawlingContext> skipGuard(Step step) {
        return (ctx, cleanups) -> {
            if (!ctx.request().skipNavigation()) {
                step.run(ctx);
            }
            return ctx;
        };
    }

    /** Runs a step inside the remaining navigation window (shared by hooks, the request and the body read). */
    private ContextMiddleware<DefaultHttpCrawlingContext, DefaultHttpCrawlingContext> windowGuard(Step step) {
        return skipGuard(ctx -> runInNavigationWindow(ctx, () -> {
            step.run(ctx);
            return null;
        }));
    }

    private String navigationTimedOutMessage() {
        return "Navigation timed out after " + httpOptions.navigationTimeout().toSeconds() + " seconds.";
    }

    /** The navigation window of a request, created on first use. */
    protected TimeBudget navigationWindow(CrawlingContext ctx) {
        return timeoutsOf(ctx).navigation(httpOptions.navigationTimeout());
    }

    private <T> T runInNavigationWindow(CrawlingContext ctx, Callable<T> body) {
        RequestTimeouts timeouts = timeoutsOf(ctx);
        TimeBudget window = timeouts.navigation(httpOptions.navigationTimeout());
        if (window.expired()) {
            throw new RequestTimeoutException(navigationTimedOutMessage());
        }
        return taskRunner().run(window, timeouts.cancel(), navigationTimedOutMessage(), body);
    }

    private DefaultHttpCrawlingContext prepareHttpRequest(CrawlingContext base, CleanupRegistrar cleanups) {
        DefaultHttpCrawlingContext ctx = createHttpContext(base);
        if (!base.request().skipNavigation()) {
            base.request().setState(RequestState.BEFORE_NAV);
        }
        return ctx;
    }

    private void makeHttpRequest(DefaultHttpCrawlingContext ctx) throws Exception {
        Request request = ctx.request();
        Session session = ctx.session();
        Optional<String> proxyUrl = ctx.proxyInfo().map(ProxyInfo::url);
        ctx.checkCancelled();
        HttpResponse response = runInNavigationWindow(ctx, () -> requestFunction(ctx, request, session, proxyUrl));
        ctx.checkCancelled();
        request.setLoadedUrl(response.url().toString());
        request.setState(RequestState.AFTER_NAV);
        ctx.setResponse(response);
    }

    private HttpResponse requestFunction(DefaultHttpCrawlingContext ctx, Request request, Session session, Optional<String> proxyUrl) throws IOException {
        HttpRequestSpec spec = getRequestSpec(request);
        RequestTimeouts timeouts = timeoutsOf(ctx);
        TimeBudget window = timeouts.navigation(httpOptions.navigationTimeout());
        CookieJar jar = httpOptions.saveResponseCookies() ? session.cookieJar() : session.cookieJar().copy();
        SendOptions.Builder send = SendOptions.builder()
                .session(session)
                .cookieJar(jar)
                .timeout(window.remainingOr(httpOptions.navigationTimeout()))
                .ignoreTlsErrors(httpOptions.ignoreTlsErrors())
                .budget(window)
                .cancel(timeouts.cancel());
        proxyUrl.ifPresent(send::proxyUrl);
        CrawlerInstrumentation.Span span = instrumentation.startHttpRequest(request);
        try {
            return httpClient.send(spec, send.build());
        } catch (RequestTimeoutException | HttpTimeoutException e) {
            span.error(e);
            session.markBad();
            throw new RequestTimeoutException("Request timed out after " + httpOptions.navigationTimeout().toSeconds() + " seconds.", e);
        } catch (IOException | RuntimeException e) {
            span.error(e);
            if (window.expired()) {
                session.markBad();
                throw new RequestTimeoutException("Request timed out after " + httpOptions.navigationTimeout().toSeconds() + " seconds.", e);
            }
            if (isProxyError(e)) {
                throw new SessionException(getMessageFromError(e, false));
            }
            throw e;
        } finally {
            span.close();
        }
    }

    /** Builds the request to send; subclasses may override to add headers. */
    protected HttpRequestSpec getRequestSpec(Request request) {
        HttpHeaders headers = new HttpHeaders();
        for (Map.Entry<String, String> h : request.headers().entrySet()) {
            if (h.getKey().equalsIgnoreCase("cookie")) {
                continue;
            }
            headers.set(h.getKey(), h.getValue());
        }
        String cookie = getCookieHeaderFromRequest(request);
        if (!cookie.isEmpty()) {
            headers.set("Cookie", cookie);
        }
        HttpRequestSpec.Builder b = HttpRequestSpec.builder(request.url()).method(request.method()).headers(headers).redirect(RedirectMode.FOLLOW);
        HttpMethod m = request.method();
        if (m == HttpMethod.POST || m == HttpMethod.PUT || m == HttpMethod.PATCH) {
            b.body(request.payload().orElse(new byte[0]));
        }
        return b.build();
    }

    /** Rejects unsupported content types up front (unless the status suggests a transient block page). */
    private void abortDownloadOfBody(DefaultHttpCrawlingContext ctx) {
        HttpResponse response = ctx.response();
        int status = response.status();
        String type = ContentTypes.parse(response).type();
        boolean transientContentType = status >= 500 || options().blockedStatusCodes().contains(status);
        if (!supportedMimeTypes.contains(type) && !supportedMimeTypes.contains("*/*") && !transientContentType) {
            ctx.request().setNoRetry(true);
            response.close();
            throw new IllegalStateException("Resource " + ctx.request().url() + " served Content-Type " + type + ", but only "
                    + String.join(", ", supportedMimeTypes) + " are allowed. Skipping resource.");
        }
    }

    private DefaultHttpCrawlingContext processHttpResponse(DefaultHttpCrawlingContext ctx, CleanupRegistrar cleanups) throws Exception {
        if (ctx.request().skipNavigation()) {
            return ctx;
        }
        ctx.checkCancelled();
        HttpResponse response = ctx.response();
        cleanups.register(error -> response.close());
        if (response.status() == 429) {
            Optional<String> retryAfter = response.headers().first("retry-after");
            if (recordDomainRateLimit(ctx.request().url(), retryAfter)) {
                response.close();
                throw new RequestThrottledException(ctx.request().url() + " responded with 429.");
            }
        }
        Decoded decoded = runInNavigationWindow(ctx, () -> {
            try {
                return parseResponse(response);
            } catch (RuntimeException e) {
                response.close();
                throw e;
            }
        });
        ctx.checkCancelled();
        ctx.setDecodedBody(decoded.bytes(), decoded.contentType(), decoded.charset());
        throwOnBlockedRequest(response.status());
        if (httpOptions.saveResponseCookies()) {
            saveCookies(ctx.session(), response);
        }
        return ctx;
    }

    private void saveCookies(Session session, HttpResponse response) {
        try {
            for (Cookie cookie : CookieUtils.getCookiesFromResponse(response)) {
                try {
                    session.cookieJar().setCookie(cookie, response.url());
                } catch (RuntimeException e) {
                    log.debug("Could not set cookie: {}", e.getMessage());
                }
            }
        } catch (RuntimeException e) {
            log.error("Could not get cookies from response", e);
        }
    }

    private record Decoded(byte[] bytes, ContentType contentType, Charset charset) {
    }

    private Decoded parseResponse(HttpResponse response) {
        int status = response.status();
        ContentType headerType = ContentTypes.parse(response);
        if (status >= 400 && status <= 599) {
            statistics().registerStatusCode(status);
        }
        byte[] bytes = response.bytes();
        boolean htmlOrXml = HttpCrawlerOptions.HTML_AND_XML_MIME_TYPES.contains(headerType.type());
        Charset charset = Charsets.resolve(headerType, httpOptions.suggestResponseEncoding(), httpOptions.forceResponseEncoding(), bytes, htmlOrXml);
        if (isErrorStatusCode(status)) {
            String body = new String(bytes, charset);
            if (headerType.type().equals(HttpCrawlerOptions.APPLICATION_JSON_MIME_TYPE)) {
                String message;
                try {
                    JsonNode tree = Json.parseTree(body);
                    JsonNode m = tree.get("message");
                    message = m != null && m.isString() ? m.asString() : Json.stringify(tree);
                } catch (RuntimeException e) {
                    message = body;
                }
                throw new IllegalStateException(status + " - " + message);
            }
            if (options().additionalHttpErrorStatusCodes().contains(status)) {
                throw new IllegalStateException(status + " - Error status code was set by user.");
            }
            throw new IllegalStateException(status + " - Internal Server Error: " + body.substring(0, Math.min(100, body.length())));
        }
        ContentType resolved = new ContentType(headerType.type(), Optional.of(charset), Optional.of(charset.name().toLowerCase(Locale.ROOT)));
        return new Decoded(bytes, resolved, charset);
    }

    private DefaultHttpCrawlingContext handleBlockedRequestByContent(DefaultHttpCrawlingContext ctx, CleanupRegistrar cleanups) {
        if (options().retryOnBlocked() && !ctx.request().skipNavigation()) {
            Optional<String> blocked = isRequestBlocked(ctx);
            if (blocked.isPresent()) {
                throw new SessionException(blocked.get());
            }
        }
        return ctx;
    }

    private Optional<String> isRequestBlocked(DefaultHttpCrawlingContext ctx) {
        if (HttpCrawlerOptions.HTML_AND_XML_MIME_TYPES.contains(ctx.contentType().type())) {
            Document doc = ctx.parseWithJsoup();
            List<String> found = new ArrayList<>();
            for (String selector : Blocked.RETRY_CSS_SELECTORS) {
                if (!doc.select(selector).isEmpty()) {
                    found.add(selector);
                }
            }
            if (!found.isEmpty()) {
                return Optional.of("Found selectors: " + String.join(", ", found));
            }
        }
        if (options().blockedStatusCodes().contains(ctx.response().status())) {
            return Optional.of("Blocked by status code " + ctx.response().status());
        }
        return Optional.empty();
    }

    @Override
    protected void captureErrorSnapshot(Throwable error, PendingContext pending) {
        if (!(statistics() instanceof Statistics stats) || stats.errorSnapshotter().isEmpty()) {
            return;
        }
        Optional<DefaultHttpCrawlingContext> http = pending.built().flatMap(c -> DelegatingCrawlingContext.find(c, DefaultHttpCrawlingContext.class));
        if (http.isEmpty() || http.get().navigationSkipped() || !http.get().hasResponse()) {
            return;
        }
        DefaultHttpCrawlingContext ctx = http.get();
        try {
            if (!HttpCrawlerOptions.HTML_AND_XML_MIME_TYPES.contains(ctx.contentType().type())) {
                return;
            }
            String body = ctx.body();
            stats.errorSnapshotter().get().captureSnapshot(error, new ErrorSnapshotter.SnapshotSource() {
                @Override public Optional<String> body() { return Optional.of(body); }
                @Override public Optional<KeyValueStore> keyValueStore() { return Optional.of(KeyValueStore.open(scope, StorageIdentifier.defaultStorage())); }
            });
        } catch (RuntimeException e) {
            log.debug("Error snapshot skipped: {}", e.toString());
        }
    }
}
