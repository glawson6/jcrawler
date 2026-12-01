package net.taptech.jcrawler.basic.loaders;

import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.core.Json;
import net.taptech.jcrawler.request.QueueOperationInfo;
import net.taptech.jcrawler.request.Readiness;
import net.taptech.jcrawler.request.Request;
import net.taptech.jcrawler.request.RequestLoader;
import net.taptech.jcrawler.request.RequestManager;
import net.taptech.jcrawler.request.RequestManagerTandem;
import net.taptech.jcrawler.request.RequestOptions;
import net.taptech.jcrawler.request.RequestQueue;
import net.taptech.jcrawler.request.StoredRequest;
import net.taptech.jcrawler.storage.RecoverableState;
import net.taptech.jcrawler.storage.StorageIdentifier;
import net.taptech.jcrawler.storage.Storages;
import net.taptech.jcrawler.utils.fetch.JdkUrlFetcher;
import net.taptech.jcrawler.utils.fetch.UrlFetcher;
import net.taptech.jcrawler.utils.glob.UrlPattern;
import net.taptech.jcrawler.utils.sitemap.ParseOptions;
import net.taptech.jcrawler.utils.sitemap.SitemapItem;
import net.taptech.jcrawler.utils.sitemap.SitemapParser;
import net.taptech.jcrawler.utils.sitemap.SitemapSource;
import net.taptech.jcrawler.utils.url.EnqueueStrategy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * A list of URLs to crawl parsed from sitemaps. Loading runs in the background on virtual threads so crawling
 * can start before the sitemaps are fully loaded; a bounded buffer provides back-pressure. State (buffered URLs,
 * parsing progress, in-progress requests) is persisted under {@code CRAWLEE_SITEMAP_REQUEST_LOADER_STATE}.
 *
 * <p>Ported from packages/basic-crawler/src/internals/sitemap-request-loader.ts.
 */
public final class SitemapRequestLoader implements RequestLoader {

    private static final Logger LOG = LoggerFactory.getLogger(SitemapRequestLoader.class);
    public static final String STATE_PERSISTENCE_KEY = "CRAWLEE_SITEMAP_REQUEST_LOADER_STATE";

    public record Options(
            List<String> sitemapUrls,
            Optional<String> proxyUrl,
            Optional<String> persistStateKey,
            boolean persistenceEnabled,
            Optional<Duration> timeout,
            int maxBufferSize,
            EnqueueStrategy enqueueStrategy,
            List<UrlPattern> include,
            List<UrlPattern> exclude,
            Optional<ParseOptions> parseOptions,
            Optional<UrlFetcher> fetcher,
            int concurrency) {

        public Options {
            sitemapUrls = sitemapUrls == null ? List.of() : List.copyOf(sitemapUrls);
            proxyUrl = proxyUrl == null ? Optional.empty() : proxyUrl;
            persistStateKey = persistStateKey == null ? Optional.empty() : persistStateKey;
            timeout = timeout == null ? Optional.empty() : timeout;
            if (maxBufferSize < 1) throw new IllegalArgumentException("maxBufferSize must be >= 1");
            enqueueStrategy = enqueueStrategy == null ? EnqueueStrategy.SAME_HOSTNAME : enqueueStrategy;
            include = include == null ? List.of() : List.copyOf(include);
            exclude = exclude == null ? List.of() : List.copyOf(exclude);
            parseOptions = parseOptions == null ? Optional.empty() : parseOptions;
            fetcher = fetcher == null ? Optional.empty() : fetcher;
            if (concurrency < 1) throw new IllegalArgumentException("concurrency must be >= 1");
        }

        public static Builder builder(List<String> sitemapUrls) {
            return new Builder(sitemapUrls);
        }

        public static Builder builder(String... sitemapUrls) {
            return new Builder(List.of(sitemapUrls));
        }

        public static final class Builder {
            private final List<String> sitemapUrls;
            private String proxyUrl;
            private String persistStateKey;
            private boolean persistenceEnabled = true;
            private Duration timeout;
            private int maxBufferSize = 200;
            private EnqueueStrategy enqueueStrategy = EnqueueStrategy.SAME_HOSTNAME;
            private final List<UrlPattern> include = new ArrayList<>();
            private final List<UrlPattern> exclude = new ArrayList<>();
            private ParseOptions parseOptions;
            private UrlFetcher fetcher;
            private int concurrency = 1;

            Builder(List<String> sitemapUrls) {
                this.sitemapUrls = sitemapUrls;
            }

            public Builder proxyUrl(String v) { proxyUrl = v; return this; }
            public Builder persistStateKey(String v) { persistStateKey = v; return this; }
            public Builder persistenceEnabled(boolean v) { persistenceEnabled = v; return this; }
            public Builder timeout(Duration v) { timeout = v; return this; }
            public Builder maxBufferSize(int v) { maxBufferSize = v; return this; }
            public Builder enqueueStrategy(EnqueueStrategy v) { enqueueStrategy = v; return this; }
            public Builder include(UrlPattern... p) { include.addAll(List.of(p)); return this; }
            public Builder include(List<UrlPattern> p) { include.addAll(p); return this; }
            public Builder exclude(UrlPattern... p) { exclude.addAll(List.of(p)); return this; }
            public Builder exclude(List<UrlPattern> p) { exclude.addAll(p); return this; }
            public Builder parseOptions(ParseOptions v) { parseOptions = v; return this; }
            public Builder fetcher(UrlFetcher v) { fetcher = v; return this; }
            public Builder concurrency(int v) { concurrency = v; return this; }

            public Options build() {
                return new Options(sitemapUrls, Optional.ofNullable(proxyUrl), Optional.ofNullable(persistStateKey), persistenceEnabled,
                        Optional.ofNullable(timeout), maxBufferSize, enqueueStrategy, include, exclude, Optional.ofNullable(parseOptions),
                        Optional.ofNullable(fetcher), concurrency);
            }
        }
    }

    /** Live state: parsing progress, buffered URLs, in-progress requests. Guarded by {@link #lock}. */
    static final class State {
        final Set<String> pendingSitemapUrls = new LinkedHashSet<>();
        final Set<String> inProgressSitemapUrls = new LinkedHashSet<>();
        final Map<String, Set<String>> inProgressEntriesPerSitemap = new LinkedHashMap<>();
        final Set<String> processedSitemapUrls = new LinkedHashSet<>();
        final List<String> restoredUrlQueue = new ArrayList<>();
        final Map<String, Request> requestData = new LinkedHashMap<>();
        boolean abortLoading;
        boolean closed;
    }

    private final Options options;
    private final CrawlerScope scope;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final ArrayBlockingQueue<String> urlQueue;
    private final Set<String> inProgress = new LinkedHashSet<>();
    private final RecoverableState<State> recoverable;
    private State state;
    private long handledUrlCount;
    private volatile boolean loadingDone;
    private int activeLoaders;

    private SitemapRequestLoader(Options options, CrawlerScope scope) {
        this.options = options;
        this.scope = scope;
        this.urlQueue = new ArrayBlockingQueue<>(options.maxBufferSize());
        this.recoverable = RecoverableState.<State>builder()
                .scope(scope)
                .persistStateKey(options.persistStateKey().orElse(STATE_PERSISTENCE_KEY))
                .persistenceEnabled(options.persistenceEnabled())
                .defaultState(() -> {
                    // As in Crawlee, the configured sitemap URLs seed a fresh state only; a restored state keeps its own progress.
                    State fresh = new State();
                    fresh.pendingSitemapUrls.addAll(options.sitemapUrls());
                    return fresh;
                })
                .serialize(s -> snapshot())
                .deserialize(this::restore)
                .build();
    }

    /** Opens the loader and starts loading the sitemaps in the background; it may not be fully loaded yet. */
    public static SitemapRequestLoader open(Options options, CrawlerScope scope) {
        SitemapRequestLoader loader = new SitemapRequestLoader(options, scope);
        Storages.purgeDefaultStorages(scope, true);
        loader.start();
        return loader;
    }

    private void start() {
        lock.lock();
        try {
            state = recoverable.initialize();
            // Restored URLs go back into the buffer first (in-progress ones were saved at the front).
            for (String url : state.restoredUrlQueue) {
                if (!urlQueue.offer(url)) {
                    LOG.warn("Restored URL queue exceeds maxBufferSize ({}); dropping {}", options.maxBufferSize(), url);
                }
            }
            state.restoredUrlQueue.clear();
            if (state.closed) {
                loadingDone = true;
                return;
            }
        } finally {
            lock.unlock();
        }
        scope.virtualExecutor().execute(() -> scope.runDetached(() -> {
            load();
            return null;
        }));
        options.timeout().ifPresent(t -> scope.scheduler().schedule(() -> abortLoading(), t.toMillis(), TimeUnit.MILLISECONDS));
    }

    public boolean isSitemapFullyLoaded() {
        lock.lock();
        try {
            return state.inProgressSitemapUrls.isEmpty() && state.pendingSitemapUrls.isEmpty();
        } finally {
            lock.unlock();
        }
    }

    public boolean isLoadingAborted() {
        lock.lock();
        try {
            return state.abortLoading;
        } finally {
            lock.unlock();
        }
    }

    /** Stops the background loading; already buffered URLs remain fetchable. */
    public void abortLoading() {
        lock.lock();
        try {
            state.abortLoading = true;
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }

    private boolean matchesPatterns(String url) {
        for (UrlPattern p : options.exclude()) {
            if (p.matches(url)) {
                return false;
            }
        }
        if (options.include().isEmpty()) {
            return true;
        }
        for (UrlPattern p : options.include()) {
            if (p.matches(url)) {
                return true;
            }
        }
        return false;
    }

    /** Blocks while the buffer is full; gives up when closed or aborted. Returns whether the URL was accepted. */
    private boolean pushNextUrl(String url) throws InterruptedException {
        if (!matchesPatterns(url)) {
            return true;
        }
        while (true) {
            lock.lock();
            try {
                if (state.closed || state.abortLoading) {
                    return false;
                }
            } finally {
                lock.unlock();
            }
            if (urlQueue.offer(url, 100, TimeUnit.MILLISECONDS)) {
                return true;
            }
        }
    }

    private boolean isUrlAlreadyEmitted(String url) {
        for (Set<String> entries : state.inProgressEntriesPerSitemap.values()) {
            if (entries.contains(url)) {
                return true;
            }
        }
        return false;
    }

    private ParseOptions parseOptionsFor() {
        ParseOptions.Builder b = options.parseOptions().map(ParseOptions::toBuilder).orElseGet(ParseOptions::builder);
        b.fetcher(options.fetcher().orElseGet(() -> options.parseOptions().map(ParseOptions::fetcher).orElseGet(JdkUrlFetcher::new)));
        options.proxyUrl().ifPresent(b::proxyUrl);
        b.maxDepth(0).emitNestedSitemaps(true).enqueueStrategy(options.enqueueStrategy());
        return b.build();
    }

    private void loadSingleSitemap(String sitemapUrl) {
        Set<String> entries;
        lock.lock();
        try {
            state.inProgressSitemapUrls.add(sitemapUrl);
            entries = state.inProgressEntriesPerSitemap.computeIfAbsent(sitemapUrl, k -> new LinkedHashSet<>());
        } finally {
            lock.unlock();
        }
        try {
            Iterator<SitemapItem> items = SitemapParser.parse(List.of(SitemapSource.remote(sitemapUrl)), parseOptionsFor());
            while (items.hasNext()) {
                SitemapItem item = items.next();
                lock.lock();
                try {
                    if (state.abortLoading) {
                        return; // left in progress so isSitemapFullyLoaded keeps reporting the abort
                    }
                    if (item instanceof SitemapItem.NestedSitemap nested) {
                        if (!state.processedSitemapUrls.contains(nested.loc()) && !state.inProgressSitemapUrls.contains(nested.loc())) {
                            state.pendingSitemapUrls.add(nested.loc());
                            changed.signalAll();
                        }
                        continue;
                    }
                    if (entries.contains(item.loc()) || isUrlAlreadyEmitted(item.loc())) {
                        continue;
                    }
                } finally {
                    lock.unlock();
                }
                if (!pushNextUrl(item.loc())) {
                    return;
                }
                lock.lock();
                try {
                    entries.add(item.loc());
                } finally {
                    lock.unlock();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        } catch (RuntimeException e) {
            LOG.error("Error loading sitemap contents from {}: {}", sitemapUrl, e.toString());
        }
        lock.lock();
        try {
            state.inProgressSitemapUrls.remove(sitemapUrl);
            state.pendingSitemapUrls.remove(sitemapUrl);
            state.inProgressEntriesPerSitemap.remove(sitemapUrl);
            state.processedSitemapUrls.add(sitemapUrl);
        } finally {
            lock.unlock();
        }
    }

    /** Coordinator: runs up to {@code concurrency} loaders until nothing is pending or loading is aborted. */
    private void load() {
        try {
            while (true) {
                String next;
                lock.lock();
                try {
                    while (true) {
                        if (state.abortLoading) {
                            next = null;
                            break;
                        }
                        Iterator<String> it = state.pendingSitemapUrls.iterator();
                        if (it.hasNext() && activeLoaders < options.concurrency()) {
                            next = it.next();
                            it.remove();
                            // Marked in progress here, under the same lock, so isSitemapFullyLoaded() never sees the gap.
                            state.inProgressSitemapUrls.add(next);
                            activeLoaders++;
                            break;
                        }
                        if (!it.hasNext() && activeLoaders == 0) {
                            next = null;
                            break;
                        }
                        changed.await(200, TimeUnit.MILLISECONDS);
                    }
                } finally {
                    lock.unlock();
                }
                if (next == null) {
                    break;
                }
                String sitemapUrl = next;
                scope.virtualExecutor().execute(() -> {
                    try {
                        loadSingleSitemap(sitemapUrl);
                    } finally {
                        lock.lock();
                        try {
                            activeLoaders--;
                            changed.signalAll();
                        } finally {
                            lock.unlock();
                        }
                    }
                });
            }
            // wait for the active loaders to finish
            lock.lock();
            try {
                while (activeLoaders > 0) {
                    changed.await(200, TimeUnit.MILLISECONDS);
                }
            } finally {
                lock.unlock();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            loadingDone = true;
            lock.lock();
            try {
                changed.signalAll();
            } finally {
                lock.unlock();
            }
        }
    }

    // --- RequestLoader ---

    @Override
    public long getTotalCount() {
        lock.lock();
        try {
            return urlQueue.size() + inProgress.size() + handledUrlCount;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public long getPendingCount() {
        lock.lock();
        try {
            return urlQueue.size() + inProgress.size();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public long getHandledCount() {
        lock.lock();
        try {
            return handledUrlCount;
        } finally {
            lock.unlock();
        }
    }

    /** Combines this loader with a request manager (a {@link RequestQueue} by default). */
    public RequestManager toTandem(RequestManager manager) {
        return new RequestManagerTandem(this, manager);
    }

    public RequestManager toTandem() {
        return new RequestManagerTandem(this, RequestQueue.open(scope, StorageIdentifier.defaultStorage()));
    }

    @Override
    public Readiness checkReadiness() {
        lock.lock();
        try {
            if (!urlQueue.isEmpty()) {
                return Readiness.READY;
            }
            if (!isSitemapFullyLoaded() && !state.abortLoading && !state.closed) {
                return Readiness.waiting();
            }
            return inProgress.isEmpty() ? Readiness.FINISHED : Readiness.waiting();
        } finally {
            lock.unlock();
        }
    }

    /** Blocks until a URL is available or loading is over (then empty). */
    @Override
    public Optional<Request> fetchNextRequest() {
        while (true) {
            lock.lock();
            try {
                if (state.closed) {
                    return Optional.empty();
                }
                String url = urlQueue.poll();
                if (url != null) {
                    return Optional.of(takeInProgress(url));
                }
                if (loadingDone || isSitemapFullyLoaded() || state.abortLoading) {
                    return Optional.empty();
                }
            } finally {
                lock.unlock();
            }
            try {
                String url = urlQueue.poll(100, TimeUnit.MILLISECONDS);
                if (url != null) {
                    lock.lock();
                    try {
                        return Optional.of(takeInProgress(url));
                    } finally {
                        lock.unlock();
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            }
        }
    }

    /** Guarded by {@link #lock}: hands a buffered URL to the consumer, reusing a restored request when there is one. */
    private Request takeInProgress(String url) {
        Request request = state.requestData.computeIfAbsent(url, u -> new Request(
                RequestOptions.builder(u).enqueueStrategy(options.enqueueStrategy()).build()));
        inProgress.add(url);
        return request;
    }

    @Override
    public Optional<QueueOperationInfo> markRequestAsHandled(Request request) {
        lock.lock();
        try {
            if (!inProgress.contains(request.url())) {
                throw new IllegalStateException("The request is not being processed (url: " + request.url() + ")");
            }
            handledUrlCount++;
            inProgress.remove(request.url());
            state.requestData.remove(request.url());
            return Optional.of(new QueueOperationInfo(request.id().orElse(request.uniqueKey()), request.uniqueKey(), true, true, false));
        } finally {
            lock.unlock();
        }
    }

    /** URLs fetched but not yet marked as handled. */
    public Set<String> inProgress() {
        lock.lock();
        try {
            return new LinkedHashSet<>(inProgress);
        } finally {
            lock.unlock();
        }
    }

    public void persistState() {
        recoverable.persistState();
    }

    /** Aborts loading, drops pending URLs and persists the state one last time. */
    public void teardown() {
        lock.lock();
        try {
            state.closed = true;
            state.abortLoading = true;
            changed.signalAll();
        } finally {
            lock.unlock();
        }
        recoverable.teardown();
    }

    // --- persistence ---

    /** The persisted record, Crawlee's {@code SitemapRequestLoaderState}. */
    private Map<String, Object> snapshot() {
        lock.lock();
        try {
            Map<String, Object> progress = new LinkedHashMap<>();
            progress.put("pendingSitemapUrls", new ArrayList<>(state.pendingSitemapUrls));
            progress.put("inProgressSitemapUrls", new ArrayList<>(state.inProgressSitemapUrls));
            Map<String, Object> perSitemap = new LinkedHashMap<>();
            state.inProgressEntriesPerSitemap.forEach((k, v) -> perSitemap.put(k, new ArrayList<>(v)));
            progress.put("inProgressEntriesPerSitemap", perSitemap);
            progress.put("processedSitemapUrls", new ArrayList<>(state.processedSitemapUrls));
            List<String> queue = new ArrayList<>(inProgress);
            queue.addAll(urlQueue);
            List<Object> requestData = new ArrayList<>();
            for (Map.Entry<String, Request> e : state.requestData.entrySet()) {
                requestData.add(List.of(e.getKey(), Json.toPlain(e.getValue().toStored())));
            }
            Map<String, Object> record = new LinkedHashMap<>();
            record.put("sitemapParsingProgress", progress);
            record.put("urlQueue", queue);
            record.put("requestData", requestData);
            record.put("abortLoading", state.abortLoading);
            record.put("closed", state.closed);
            return record;
        } finally {
            lock.unlock();
        }
    }

    @SuppressWarnings("unchecked")
    private State restore(Object raw) {
        State s = new State();
        if (!(raw instanceof Map<?, ?> m)) {
            return s;
        }
        Object progressRaw = m.get("sitemapParsingProgress");
        if (progressRaw instanceof Map<?, ?> p) {
            Set<String> inProgressSitemaps = new LinkedHashSet<>(strings(p.get("inProgressSitemapUrls")));
            Object legacy = p.get("inProgressSitemapUrl");
            if (legacy instanceof String ls && !(p.get("inProgressSitemapUrls") instanceof Collection<?>)) {
                inProgressSitemaps.add(ls);
            }
            if (p.get("inProgressEntriesPerSitemap") instanceof Map<?, ?> per) {
                per.forEach((k, v) -> s.inProgressEntriesPerSitemap.put(String.valueOf(k), new LinkedHashSet<>(strings(v))));
            } else if (legacy instanceof String ls && p.get("inProgressEntries") instanceof Collection<?> le) {
                s.inProgressEntriesPerSitemap.put(ls, new LinkedHashSet<>(strings(le)));
            }
            // Interrupted sitemaps are re-parsed; inProgressEntriesPerSitemap skips what they already emitted.
            s.pendingSitemapUrls.addAll(strings(p.get("pendingSitemapUrls")));
            s.pendingSitemapUrls.addAll(inProgressSitemaps);
            s.processedSitemapUrls.addAll(strings(p.get("processedSitemapUrls")));
        }
        if (m.get("requestData") instanceof Collection<?> rd) {
            for (Object entry : rd) {
                if (entry instanceof List<?> pair && pair.size() == 2 && pair.get(1) instanceof Map<?, ?> stored) {
                    try {
                        s.requestData.put(String.valueOf(pair.get(0)), Request.fromStored(Json.mapper().convertValue(stored, StoredRequest.class)));
                    } catch (RuntimeException e) {
                        LOG.debug("Dropping unreadable persisted request: {}", e.toString());
                    }
                }
            }
        }
        s.restoredUrlQueue.addAll(strings(m.get("urlQueue")));
        s.abortLoading = Boolean.TRUE.equals(m.get("abortLoading"));
        s.closed = Boolean.TRUE.equals(m.get("closed"));
        return s;
    }

    private static List<String> strings(Object raw) {
        List<String> out = new ArrayList<>();
        if (raw instanceof Collection<?> c) {
            for (Object o : c) {
                if (o != null) {
                    out.add(String.valueOf(o));
                }
            }
        }
        return out;
    }
}
