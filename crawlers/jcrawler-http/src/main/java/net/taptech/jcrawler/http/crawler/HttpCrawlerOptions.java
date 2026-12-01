package net.taptech.jcrawler.http.crawler;

import net.taptech.jcrawler.basic.crawler.BasicCrawlerOptions;
import net.taptech.jcrawler.basic.crawler.CrawlingContext;
import net.taptech.jcrawler.basic.crawler.ErrorHandler;
import net.taptech.jcrawler.basic.crawler.RequestHandler;
import net.taptech.jcrawler.basic.crawler.RobotsTxtPolicy;
import net.taptech.jcrawler.basic.crawler.SkippedRequestCallback;
import net.taptech.jcrawler.basic.pipeline.ContextMiddleware;
import net.taptech.jcrawler.basic.session.SessionPool;
import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.http.HttpClient;
import net.taptech.jcrawler.proxy.ProxyConfiguration;
import net.taptech.jcrawler.request.RequestLoader;
import net.taptech.jcrawler.request.RequestManager;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Options of {@link HttpCrawler}: the {@link BasicCrawlerOptions} plus navigation settings.
 *
 * <p>Ported from packages/http-crawler/src/internals/http-crawler.ts ({@code HttpCrawlerOptions}).
 */
public record HttpCrawlerOptions<C extends HttpCrawlingContext>(
        BasicCrawlerOptions<C> basic,
        Duration navigationTimeout,
        boolean ignoreTlsErrors,
        List<NavigationHook<? super C>> preNavigationHooks,
        List<NavigationHook<? super C>> postNavigationHooks,
        Set<String> additionalMimeTypes,
        Optional<String> suggestResponseEncoding,
        Optional<String> forceResponseEncoding,
        boolean saveResponseCookies) {

    public static final Set<String> HTML_AND_XML_MIME_TYPES = Set.of("text/html", "text/xml", "application/xhtml+xml", "application/xml");
    public static final String APPLICATION_JSON_MIME_TYPE = "application/json";

    public HttpCrawlerOptions {
        if (basic == null) throw new IllegalArgumentException("basic options are required");
        if (navigationTimeout == null || !navigationTimeout.isPositive()) throw new IllegalArgumentException("navigationTimeout must be > 0");
        preNavigationHooks = preNavigationHooks == null ? List.of() : List.copyOf(preNavigationHooks);
        postNavigationHooks = postNavigationHooks == null ? List.of() : List.copyOf(postNavigationHooks);
        Set<String> mimes = new LinkedHashSet<>();
        for (String mime : additionalMimeTypes == null ? Set.<String>of() : additionalMimeTypes) {
            mimes.add(normalizeMimeType(mime));
        }
        additionalMimeTypes = Set.copyOf(mimes);
        suggestResponseEncoding = suggestResponseEncoding == null ? Optional.empty() : suggestResponseEncoding;
        forceResponseEncoding = forceResponseEncoding == null ? Optional.empty() : forceResponseEncoding;
    }

    static String normalizeMimeType(String mime) {
        if (mime == null) throw new IllegalArgumentException("Can not parse mime type null from \"options.additionalMimeTypes\".");
        if (mime.equals("*/*")) return mime;
        String type = mime.split(";")[0].trim().toLowerCase(Locale.ROOT);
        if (!type.matches("[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+")) {
            throw new IllegalArgumentException("Can not parse mime type " + mime + " from \"options.additionalMimeTypes\".");
        }
        return type;
    }

    /** All MIME types the crawler accepts: HTML, XML, JSON plus the additional ones. */
    public Set<String> supportedMimeTypes() {
        Set<String> all = new LinkedHashSet<>(HTML_AND_XML_MIME_TYPES);
        all.add(APPLICATION_JSON_MIME_TYPE);
        all.addAll(additionalMimeTypes);
        return all;
    }

    public static <C extends HttpCrawlingContext> Builder<C> builder() {
        return new Builder<>();
    }

    public static final class Builder<C extends HttpCrawlingContext> {
        private final BasicCrawlerOptions.Builder<C> basic = BasicCrawlerOptions.builder();
        private Duration navigationTimeout = Duration.ofSeconds(30);
        private boolean ignoreTlsErrors;
        private final List<NavigationHook<? super C>> preNavigationHooks = new ArrayList<>();
        private final List<NavigationHook<? super C>> postNavigationHooks = new ArrayList<>();
        private final Set<String> additionalMimeTypes = new LinkedHashSet<>();
        private String suggestResponseEncoding;
        private String forceResponseEncoding;
        private boolean saveResponseCookies = true;

        /** Direct access to the underlying {@link BasicCrawlerOptions.Builder} for options without a shortcut here. */
        public BasicCrawlerOptions.Builder<C> basic() { return basic; }
        public Builder<C> basic(Consumer<BasicCrawlerOptions.Builder<C>> configure) { configure.accept(basic); return this; }

        public Builder<C> navigationTimeout(Duration v) { navigationTimeout = v; return this; }
        public Builder<C> navigationTimeoutSecs(long secs) { navigationTimeout = Duration.ofSeconds(secs); return this; }
        public Builder<C> ignoreTlsErrors(boolean v) { ignoreTlsErrors = v; return this; }
        public Builder<C> preNavigationHook(NavigationHook<? super C> v) { preNavigationHooks.add(v); return this; }
        public Builder<C> postNavigationHook(NavigationHook<? super C> v) { postNavigationHooks.add(v); return this; }
        public Builder<C> additionalMimeTypes(String... v) { additionalMimeTypes.addAll(List.of(v)); return this; }
        public Builder<C> additionalMimeTypes(Set<String> v) { additionalMimeTypes.addAll(v); return this; }
        public Builder<C> suggestResponseEncoding(String v) { suggestResponseEncoding = v; return this; }
        public Builder<C> forceResponseEncoding(String v) { forceResponseEncoding = v; return this; }
        public Builder<C> saveResponseCookies(boolean v) { saveResponseCookies = v; return this; }

        // --- shortcuts to the most used basic options ---
        public Builder<C> requestHandler(RequestHandler<C> v) { basic.requestHandler(v); return this; }
        public Builder<C> extendContext(ContextMiddleware<CrawlingContext, ? extends CrawlingContext> v) { basic.extendContext(v); return this; }
        public Builder<C> errorHandler(ErrorHandler<C> v) { basic.errorHandler(v); return this; }
        public Builder<C> failedRequestHandler(ErrorHandler<C> v) { basic.failedRequestHandler(v); return this; }
        public Builder<C> requestList(RequestLoader v) { basic.requestList(v); return this; }
        public Builder<C> requestManager(RequestManager v) { basic.requestManager(v); return this; }
        public Builder<C> requestHandlerTimeout(Duration v) { basic.requestHandlerTimeout(v); return this; }
        public Builder<C> requestHandlerTimeoutSecs(long secs) { basic.requestHandlerTimeoutSecs(secs); return this; }
        public Builder<C> maxRequestRetries(int v) { basic.maxRequestRetries(v); return this; }
        public Builder<C> maxRequestsPerCrawl(Long v) { basic.maxRequestsPerCrawl(v); return this; }
        public Builder<C> maxCrawlDepth(Integer v) { basic.maxCrawlDepth(v); return this; }
        public Builder<C> sameDomainDelay(Duration v) { basic.sameDomainDelay(v); return this; }
        public Builder<C> minConcurrency(Integer v) { basic.minConcurrency(v); return this; }
        public Builder<C> maxConcurrency(Integer v) { basic.maxConcurrency(v); return this; }
        public Builder<C> initialConcurrency(Integer v) { basic.initialConcurrency(v); return this; }
        public Builder<C> maxRequestsPerMinute(Integer v) { basic.maxRequestsPerMinute(v); return this; }
        public Builder<C> keepAlive(boolean v) { basic.keepAlive(v); return this; }
        public Builder<C> sessionPool(SessionPool v) { basic.sessionPool(v); return this; }
        public Builder<C> proxyConfiguration(ProxyConfiguration v) { basic.proxyConfiguration(v); return this; }
        public Builder<C> blockedStatusCodes(Set<Integer> v) { basic.blockedStatusCodes(v); return this; }
        public Builder<C> retryOnBlocked(boolean v) { basic.retryOnBlocked(v); return this; }
        public Builder<C> respectRobotsTxtFile(boolean v) { basic.respectRobotsTxtFile(v); return this; }
        public Builder<C> respectRobotsTxtFile(RobotsTxtPolicy v) { basic.respectRobotsTxtFile(v); return this; }
        public Builder<C> onSkippedRequest(SkippedRequestCallback v) { basic.onSkippedRequest(v); return this; }
        public Builder<C> httpClient(HttpClient v) { basic.httpClient(v); return this; }
        public Builder<C> scope(CrawlerScope v) { basic.scope(v); return this; }
        public Builder<C> id(String v) { basic.id(v); return this; }
        public Builder<C> ignoreHttpErrorStatusCodes(Set<Integer> v) { basic.ignoreHttpErrorStatusCodes(v); return this; }
        public Builder<C> additionalHttpErrorStatusCodes(Set<Integer> v) { basic.additionalHttpErrorStatusCodes(v); return this; }
        public Builder<C> statusMessageLoggingInterval(Duration v) { basic.statusMessageLoggingInterval(v); return this; }

        public HttpCrawlerOptions<C> build() {
            return new HttpCrawlerOptions<>(basic.build(), navigationTimeout, ignoreTlsErrors, preNavigationHooks, postNavigationHooks,
                    additionalMimeTypes, Optional.ofNullable(suggestResponseEncoding), Optional.ofNullable(forceResponseEncoding), saveResponseCookies);
        }
    }
}
