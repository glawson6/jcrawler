package net.taptech.jcrawler.basic.crawler;

import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions;
import net.taptech.jcrawler.core.CancellationToken;
import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.core.TimeBudget;
import net.taptech.jcrawler.http.HttpResponse;
import net.taptech.jcrawler.http.SendOptions;
import net.taptech.jcrawler.proxy.ProxyInfo;
import net.taptech.jcrawler.request.AddRequestsBatchedResult;
import net.taptech.jcrawler.request.Request;
import net.taptech.jcrawler.request.RequestSource;
import net.taptech.jcrawler.session.Session;
import net.taptech.jcrawler.storage.KeyValueStore;
import net.taptech.jcrawler.storage.StorageIdentifier;
import org.slf4j.Logger;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * What every request handler receives. Crawler-specific contexts extend this interface.
 *
 * <p>Ported from packages/basic-crawler/src/internals/crawlers/crawler-commons.ts
 * ({@code RestrictedCrawlingContext} and {@code CrawlingContext}).
 */
public interface CrawlingContext {

    /** Unique id of this crawling attempt. */
    String id();

    Request request();

    Session session();

    Optional<ProxyInfo> proxyInfo();

    Logger log();

    CrawlerScope scope();

    /** Remaining time for the request handler; see {@link #extendTimeout}. */
    TimeBudget budget();

    CancellationToken cancellation();

    /** Throws {@link net.taptech.jcrawler.errors.CancelledException} once the request was cancelled (timeout, shutdown). */
    default void checkCancelled() {
        cancellation().checkpoint();
    }

    // --- storage helpers ---

    void pushData(Map<String, Object> item);

    void pushData(List<Map<String, Object>> items);

    void pushData(List<Map<String, Object>> items, StorageIdentifier datasetIdentifier);

    /** Adds requests; child requests get {@code crawlDepth + 1}. */
    AddRequestsBatchedResult addRequests(List<? extends RequestSource> requests, EnqueueUrlsOptions options);

    default AddRequestsBatchedResult addRequests(List<? extends RequestSource> requests) {
        return addRequests(requests, EnqueueUrlsOptions.defaults());
    }

    /** Crawler-scoped mutable state persisted under {@code CRAWLEE_STATE_<crawlerId>}. */
    Map<String, Object> useState(Supplier<Map<String, Object>> defaultValue);

    default Map<String, Object> useState() {
        return useState(java.util.LinkedHashMap::new);
    }

    KeyValueStore getKeyValueStore();

    KeyValueStore getKeyValueStore(StorageIdentifier identifier);

    /** Ends processing as skipped (no retry, no failure, storage rolled back). Never returns. */
    void skipRequest(String message);

    default void skipRequest() {
        skipRequest(null);
    }

    // --- networking ---

    /** Sends an HTTP request through the crawler's client with this request's session and cookies. */
    HttpResponse sendRequest(SendRequestOverrides overrides, SendOptions options) throws IOException;

    default HttpResponse sendRequest() throws IOException {
        return sendRequest(SendRequestOverrides.none(), SendOptions.none());
    }

    default HttpResponse sendRequest(SendRequestOverrides overrides) throws IOException {
        return sendRequest(overrides, SendOptions.none());
    }

    // --- lifecycle ---

    /** Runs after the request settles (success or failure), in reverse registration order. */
    void registerDeferredCleanup(Cleanup cleanup);

    /** Runs after the storage transaction commits; receives the commit error, if any. */
    void afterStorageCommit(Consumer<Optional<Throwable>> callback);

    /** Extends the handler, navigation and internal budgets of this request. */
    void extendTimeout(Duration extra);
}
