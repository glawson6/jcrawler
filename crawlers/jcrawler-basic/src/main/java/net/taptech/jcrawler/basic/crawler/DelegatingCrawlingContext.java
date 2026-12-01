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
 * Forwards every {@link CrawlingContext} method to a delegate. Crawler-specific contexts extend this and add
 * their members (the Java equivalent of Crawlee merging properties into the context object).
 */
public abstract class DelegatingCrawlingContext implements CrawlingContext {

    protected final CrawlingContext delegate;

    protected DelegatingCrawlingContext(CrawlingContext delegate) {
        this.delegate = delegate;
    }

    public CrawlingContext delegate() {
        return delegate;
    }

    @Override public String id() { return delegate.id(); }
    @Override public Request request() { return delegate.request(); }
    @Override public Session session() { return delegate.session(); }
    @Override public Optional<ProxyInfo> proxyInfo() { return delegate.proxyInfo(); }
    @Override public Logger log() { return delegate.log(); }
    @Override public CrawlerScope scope() { return delegate.scope(); }
    @Override public TimeBudget budget() { return delegate.budget(); }
    @Override public CancellationToken cancellation() { return delegate.cancellation(); }
    @Override public void pushData(Map<String, Object> item) { delegate.pushData(item); }
    @Override public void pushData(List<Map<String, Object>> items) { delegate.pushData(items); }
    @Override public void pushData(List<Map<String, Object>> items, StorageIdentifier datasetIdentifier) { delegate.pushData(items, datasetIdentifier); }
    @Override public AddRequestsBatchedResult addRequests(List<? extends RequestSource> requests, EnqueueUrlsOptions options) { return delegate.addRequests(requests, options); }
    @Override public Map<String, Object> useState(Supplier<Map<String, Object>> defaultValue) { return delegate.useState(defaultValue); }
    @Override public KeyValueStore getKeyValueStore() { return delegate.getKeyValueStore(); }
    @Override public KeyValueStore getKeyValueStore(StorageIdentifier identifier) { return delegate.getKeyValueStore(identifier); }
    @Override public void skipRequest(String message) { delegate.skipRequest(message); }
    @Override public HttpResponse sendRequest(SendRequestOverrides overrides, SendOptions options) throws IOException { return delegate.sendRequest(overrides, options); }
    @Override public void registerDeferredCleanup(Cleanup cleanup) { delegate.registerDeferredCleanup(cleanup); }
    @Override public void afterStorageCommit(Consumer<Optional<Throwable>> callback) { delegate.afterStorageCommit(callback); }
    @Override public void extendTimeout(Duration extra) { delegate.extendTimeout(extra); }

    /** Unwraps to the innermost delegate of the given type, if any. */
    public static <T> Optional<T> find(CrawlingContext ctx, Class<T> type) {
        CrawlingContext current = ctx;
        while (current != null) {
            if (type.isInstance(current)) {
                return Optional.of(type.cast(current));
            }
            current = current instanceof DelegatingCrawlingContext d ? d.delegate : null;
        }
        return Optional.empty();
    }
}
