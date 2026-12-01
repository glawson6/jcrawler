package net.taptech.jcrawler.basic.crawler;

import net.taptech.jcrawler.basic.errors.ContextPipelineInterruptedException;
import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions;
import net.taptech.jcrawler.basic.pipeline.CleanupRegistrar;
import net.taptech.jcrawler.core.CancellationToken;
import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.core.TimeBudget;
import net.taptech.jcrawler.http.HttpResponse;
import net.taptech.jcrawler.http.SendOptions;
import net.taptech.jcrawler.proxy.ProxyInfo;
import net.taptech.jcrawler.request.AddRequestsBatchedResult;
import net.taptech.jcrawler.request.Request;
import net.taptech.jcrawler.request.RequestOptions;
import net.taptech.jcrawler.request.RequestSource;
import net.taptech.jcrawler.session.Session;
import net.taptech.jcrawler.storage.KeyValueStore;
import net.taptech.jcrawler.storage.StorageIdentifier;
import net.taptech.jcrawler.storage.StorageTransaction;
import net.taptech.jcrawler.storage.StorageTransactions;
import org.slf4j.Logger;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The base crawling context built by {@link BasicCrawler}'s pipeline.
 *
 * <p>Ported from the {@code #createBaseContext} / {@code #createContextHelpers} stages of basic-crawler.ts.
 */
public final class DefaultCrawlingContext implements CrawlingContext {

    private final String id;
    private final Request request;
    private final Session session;
    private final Logger log;
    private final BasicCrawler<?> crawler;
    private final RequestTimeouts timeouts;
    private final CleanupRegistrar cleanups;
    private final SendRequestFunction sendRequest;

    DefaultCrawlingContext(String id, Request request, Session session, Logger log, BasicCrawler<?> crawler,
                           RequestTimeouts timeouts, CleanupRegistrar cleanups, SendRequestFunction sendRequest) {
        this.id = id;
        this.request = request;
        this.session = session;
        this.log = log;
        this.crawler = crawler;
        this.timeouts = timeouts;
        this.cleanups = cleanups;
        this.sendRequest = sendRequest;
    }

    public RequestTimeouts timeouts() {
        return timeouts;
    }

    public BasicCrawler<?> crawler() {
        return crawler;
    }

    @Override public String id() { return id; }
    @Override public Request request() { return request; }
    @Override public Session session() { return session; }
    @Override public Optional<ProxyInfo> proxyInfo() { return session.proxyInfo(); }
    @Override public Logger log() { return log; }
    @Override public CrawlerScope scope() { return crawler.scope(); }
    @Override public TimeBudget budget() { return timeouts.handler(); }
    @Override public CancellationToken cancellation() { return timeouts.cancel(); }

    @Override
    public void pushData(Map<String, Object> item) {
        checkCancelled();
        crawler.pushData(item);
    }

    @Override
    public void pushData(List<Map<String, Object>> items) {
        checkCancelled();
        crawler.pushData(items, Optional.empty());
    }

    @Override
    public void pushData(List<Map<String, Object>> items, StorageIdentifier datasetIdentifier) {
        checkCancelled();
        crawler.pushData(items, Optional.ofNullable(datasetIdentifier));
    }

    @Override
    public AddRequestsBatchedResult addRequests(List<? extends RequestSource> requests, EnqueueUrlsOptions options) {
        checkCancelled();
        int depth = request.crawlDepth() + 1;
        List<RequestSource> withDepth = new ArrayList<>(requests.size());
        for (RequestSource source : requests) {
            withDepth.add(withCrawlDepth(source, depth));
        }
        return crawler.addRequests(withDepth, options);
    }

    /** Crawlee's {@code addCrawlDepthRequestGenerator}: child requests get {@code depth} unless they carry one. */
    static RequestSource withCrawlDepth(RequestSource source, int depth) {
        return switch (source) {
            case RequestSource.Url u -> RequestSource.of(RequestOptions.builder(u.url()).crawlDepth(depth).build());
            case RequestSource.Options o -> o.options().crawlDepth().isPresent() ? o
                    : RequestSource.of(o.options().toBuilder().crawlDepth(depth).build());
            case RequestSource.Ready r -> {
                if (r.request().internals().crawlDepth().isEmpty()) {
                    r.request().setCrawlDepth(depth);
                }
                yield r;
            }
            case RequestSource.FromUrlList f -> f.shared().crawlDepth().isPresent() ? f
                    : new RequestSource.FromUrlList(f.requestsFromUrl(), f.regex(), f.shared().toBuilder().crawlDepth(depth).build());
        };
    }

    @Override
    public Map<String, Object> useState(Supplier<Map<String, Object>> defaultValue) {
        return crawler.useState(defaultValue);
    }

    @Override
    public KeyValueStore getKeyValueStore() {
        return KeyValueStore.open(scope(), StorageIdentifier.defaultStorage());
    }

    @Override
    public KeyValueStore getKeyValueStore(StorageIdentifier identifier) {
        return KeyValueStore.open(scope(), identifier == null ? StorageIdentifier.defaultStorage() : identifier);
    }

    @Override
    public void skipRequest(String message) {
        log.debug("Skipping request {} ({}){}", request.url(), request.id().orElse("?"), message == null ? "" : ": " + message);
        throw new ContextPipelineInterruptedException(SkippedRequestReason.MANUAL, message);
    }

    @Override
    public HttpResponse sendRequest(SendRequestOverrides overrides, SendOptions options) throws IOException {
        checkCancelled();
        SendOptions withBudget = options.budget().isPresent() ? options
                : SendOptions.builder().session(options.session().orElse(null)).cookieJar(options.cookieJar().orElse(null))
                .timeout(options.timeout().orElse(null)).proxyUrl(options.proxyUrl().orElse(null))
                .ignoreTlsErrors(options.ignoreTlsErrors()).budget(timeouts.handler()).cancel(timeouts.cancel()).build();
        return sendRequest.send(overrides, withBudget);
    }

    @Override
    public void registerDeferredCleanup(Cleanup cleanup) {
        cleanups.register(error -> {
            try {
                cleanup.run(error);
            } catch (Exception e) {
                log.debug("Error in deferred cleanup", e);
            }
        });
    }

    @Override
    public void afterStorageCommit(Consumer<Optional<Throwable>> callback) {
        Optional<StorageTransaction> tx = StorageTransactions.current();
        if (tx.isEmpty()) {
            throw new IllegalStateException("afterStorageCommit() needs an active storage transaction, and there is none. "
                    + "With transactionalStorage disabled the request's writes are applied as they are made, "
                    + "so they throw at the call site instead of at commit time.");
        }
        tx.get().afterCommit(callback);
    }

    @Override
    public void extendTimeout(Duration extra) {
        timeouts.extendAll(extra);
        crawler.extendRequestProcessingTime(request, extra);
    }
}
