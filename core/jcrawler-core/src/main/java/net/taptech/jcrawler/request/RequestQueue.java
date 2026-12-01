package net.taptech.jcrawler.request;

import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.core.Json;
import net.taptech.jcrawler.events.EventType;
import net.taptech.jcrawler.http.HttpClient;
import net.taptech.jcrawler.storage.JournalEntry;
import net.taptech.jcrawler.storage.RequestQueueBackend;
import net.taptech.jcrawler.storage.RequestQueueInfo;
import net.taptech.jcrawler.storage.StorageBackend;
import net.taptech.jcrawler.storage.StorageIdentifier;
import net.taptech.jcrawler.storage.StorageInstanceManager;
import net.taptech.jcrawler.storage.StorageTransaction;
import net.taptech.jcrawler.storage.StorageTransactions;
import net.taptech.jcrawler.storage.StorageType;
import net.taptech.jcrawler.storage.StorageWritePolicy;
import net.taptech.jcrawler.storage.Storages;
import net.taptech.jcrawler.storage.TransactionParticipant;
import net.taptech.jcrawler.storage.Transactions;
import net.taptech.jcrawler.utils.Hashing;
import net.taptech.jcrawler.utils.LruCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A queue of URLs to crawl, deduplicated by {@code uniqueKey}, backed by a {@link RequestQueueBackend}.
 * Participates in storage transactions: under the {@code DEFERRED} policy additions are buffered until
 * commit, under {@code WRITE_THROUGH} they are written immediately and journaled for introspection.
 *
 * <p>Ported from packages/core/src/storages/request-queue.ts.
 */
public final class RequestQueue implements RequestManager, TransactionParticipant {

    private static final Logger LOG = LoggerFactory.getLogger(RequestQueue.class);
    static final int MAX_CACHED_REQUESTS = 2_000_000;

    /** Options for {@link #open}. */
    public record OpenOptions(Optional<String> proxyUrl, Optional<HttpClient> httpClient) {
        public OpenOptions {
            proxyUrl = proxyUrl == null ? Optional.empty() : proxyUrl;
            httpClient = httpClient == null ? Optional.empty() : httpClient;
        }

        public static OpenOptions defaults() {
            return new OpenOptions(Optional.empty(), Optional.empty());
        }
    }

    record CachedRequest(String id, boolean isHandled, String uniqueKey, boolean forefront) {
    }

    private final CrawlerScope scope;
    private final String id;
    private final Optional<String> name;
    private final RequestQueueBackend backend;
    private final LruCache<String, CachedRequest> requestCache = new LruCache<>(MAX_CACHED_REQUESTS);
    private final RequestDeduplicationCache seenCache = new RequestDeduplicationCache();
    private final AtomicInteger inProgressBatchCount = new AtomicInteger();
    private volatile boolean pausedForMigration;
    private volatile Duration expectedRequestProcessingTime = Duration.ZERO;
    private volatile Optional<String> proxyUrl = Optional.empty();
    private volatile Optional<HttpClient> httpClient = Optional.empty();

    RequestQueue(CrawlerScope scope, RequestQueueInfo info, RequestQueueBackend backend) {
        this.scope = scope;
        this.id = info.id();
        this.name = info.name();
        this.backend = backend;
        scope.eventManager().on(EventType.MIGRATING, Object.class, e -> pausedForMigration = true);
    }

    // --- open ---

    public static RequestQueue open() {
        return open(CrawlerScope.current(), (StorageIdentifier) null, OpenOptions.defaults());
    }

    public static RequestQueue open(CrawlerScope scope) {
        return open(scope, (StorageIdentifier) null, OpenOptions.defaults());
    }

    public static RequestQueue open(CrawlerScope scope, String idOrName) {
        return open(scope, Storages.resolveIdentifier(scope, idOrName, StorageType.REQUEST_QUEUE), OpenOptions.defaults());
    }

    public static RequestQueue open(CrawlerScope scope, StorageIdentifier identifier) {
        return open(scope, identifier, OpenOptions.defaults());
    }

    public static RequestQueue open(CrawlerScope scope, StorageIdentifier identifier, OpenOptions options) {
        Objects.requireNonNull(scope, "scope");
        Storages.purgeDefaultStorages(scope, true);
        StorageIdentifier resolved = identifier == null ? StorageIdentifier.defaultStorage() : identifier;
        StorageBackend storageBackend = scope.storageBackend();
        String cacheKey = StorageInstanceManager.key(storageBackend.cacheKey(), StorageType.REQUEST_QUEUE, Storages.instanceKey(resolved));
        RequestQueue queue = scope.storages().openStorage(cacheKey, () -> {
            RequestQueueBackend backend = storageBackend.createRequestQueueBackend(resolved);
            RequestQueueInfo info = backend.getMetadata();
            RequestQueue q = new RequestQueue(scope, info, backend);
            scope.storages().alias(StorageInstanceManager.key(storageBackend.cacheKey(), StorageType.REQUEST_QUEUE, "id:" + info.id()), q);
            info.name().ifPresent(n -> scope.storages().alias(StorageInstanceManager.key(storageBackend.cacheKey(), StorageType.REQUEST_QUEUE, "name:" + n), q));
            return q;
        });
        OpenOptions o = options == null ? OpenOptions.defaults() : options;
        if (o.proxyUrl().isPresent()) {
            queue.proxyUrl = o.proxyUrl();
        }
        if (o.httpClient().isPresent()) {
            queue.httpClient = o.httpClient();
        }
        return queue;
    }

    public String id() { return id; }
    public Optional<String> name() { return name; }
    public RequestQueueBackend backend() { return backend; }
    public CrawlerScope scope() { return scope; }

    // --- counts / info ---

    public RequestQueueInfo getInfo() {
        RequestQueueInfo meta = backend.getMetadata();
        Optional<StorageTransaction> tx = StorageTransactions.current();
        int buffered = tx.isPresent() ? bufferedRequests(tx.get()).size() : 0;
        if (buffered == 0) {
            return meta;
        }
        return new RequestQueueInfo(meta.id(), meta.name(), meta.createdAt(), meta.modifiedAt(), meta.accessedAt(),
                meta.totalRequestCount() + buffered, meta.handledRequestCount(), meta.pendingRequestCount() + buffered);
    }

    @Override
    public long getTotalCount() {
        return getInfo().totalRequestCount();
    }

    @Override
    public long getPendingCount() {
        RequestQueueInfo info = getInfo();
        return info.totalRequestCount() - info.handledRequestCount();
    }

    @Override
    public long getHandledCount() {
        return getInfo().handledRequestCount();
    }

    // --- adding ---

    private static Request toRequest(RequestSource source) {
        return switch (source) {
            case RequestSource.Url u -> Request.of(u.url());
            case RequestSource.Options o -> new Request(o.options());
            case RequestSource.Ready r -> r.request();
            case RequestSource.FromUrlList f -> throw new IllegalArgumentException("requestsFromUrl sources must be expanded first");
        };
    }

    @Override
    public QueueOperationInfo addRequest(RequestSource source, boolean forefront) {
        Objects.requireNonNull(source, "source");
        if (source instanceof RequestSource.FromUrlList list) {
            List<RequestOptions> fetched = fetchRequestsFromUrl(list);
            List<ProcessedRequest> added = addFetchedRequests(list, fetched, forefront);
            if (added.isEmpty()) {
                return new QueueOperationInfo("", "", false, false, forefront);
            }
            ProcessedRequest p = added.get(0);
            return new QueueOperationInfo(p.requestId(), p.uniqueKey(), p.wasAlreadyPresent(), p.wasAlreadyHandled(), forefront);
        }
        Request request = toRequest(source);
        Optional<StorageTransaction> tx = StorageTransactions.current();
        if (tx.isPresent() && tx.get().writePolicy().requestQueue() == StorageWritePolicy.RequestQueueWriteMode.DEFERRED) {
            return addRequestDeferred(tx.get(), request, forefront, bufferedRequests(tx.get()));
        }
        String cacheKey = Hashing.requestId(request.uniqueKey());
        Optional<CachedRequest> cached = requestCache.get(cacheKey);
        if (cached.isPresent()) {
            request.setId(cached.get().id());
            recordJournalEntry(tx, List.of(request), forefront, true);
            return new QueueOperationInfo(cached.get().id(), cached.get().uniqueKey(), true, cached.get().isHandled(), forefront);
        }
        BatchAddRequestsResult result = backend.addBatchOfRequests(List.of(request.toStored()), forefront);
        recordJournalEntry(tx, List.of(request), forefront, true);
        if (result.processedRequests().isEmpty()) {
            throw new IllegalArgumentException("The request queue rejected the request: " + request.url());
        }
        ProcessedRequest p = result.processedRequests().get(0);
        request.setId(p.requestId());
        QueueOperationInfo info = new QueueOperationInfo(p.requestId(), request.uniqueKey(), p.wasAlreadyPresent(), p.wasAlreadyHandled(), forefront);
        cacheRequest(cacheKey, info);
        seenCache.add(cacheKey, p.requestId());
        return info;
    }

    private void recordJournalEntry(Optional<StorageTransaction> tx, List<Request> requests, boolean forefront, boolean writeThrough) {
        if (tx.isEmpty() || !tx.get().isOpen() || requests.isEmpty()) {
            return;
        }
        List<JournalEntry.JournaledRequest> journaled = new ArrayList<>(requests.size());
        for (Request r : requests) {
            journaled.add(new JournalEntry.JournaledRequest(r.url(), r.uniqueKey(), r.label(), Optional.empty()));
        }
        tx.get().recordJournalEntry(new JournalEntry.RequestQueueEntry(this, journaled, forefront, writeThrough));
    }

    /** Requests buffered by the transaction for this queue (deferred policy only), keyed by uniqueKey. */
    private Map<String, StoredRequest> bufferedRequests(StorageTransaction tx) {
        Map<String, StoredRequest> buffered = new LinkedHashMap<>();
        if (tx.writePolicy().requestQueue() != StorageWritePolicy.RequestQueueWriteMode.DEFERRED) {
            return buffered;
        }
        for (JournalEntry e : tx.journal()) {
            if (e instanceof JournalEntry.RequestQueueEntry rq && rq.participant() == this) {
                for (JournalEntry.JournaledRequest r : rq.requests()) {
                    r.snapshot().ifPresent(s -> buffered.put(r.uniqueKey(), s));
                }
            }
        }
        return buffered;
    }

    private QueueOperationInfo addRequestDeferred(StorageTransaction tx, Request request, boolean forefront, Map<String, StoredRequest> buffered) {
        String provisionalId = Hashing.requestId(request.uniqueKey());
        if (buffered.containsKey(request.uniqueKey())) {
            recordJournalEntry(Optional.of(tx), List.of(request), forefront, false);
            return new QueueOperationInfo(provisionalId, request.uniqueKey(), true, false, forefront);
        }
        Optional<CachedRequest> cached = requestCache.get(provisionalId);
        String knownId = cached.map(CachedRequest::id).orElseGet(() -> seenCache.get(provisionalId));
        if (knownId != null) {
            recordJournalEntry(Optional.of(tx), List.of(request), forefront, false);
            return new QueueOperationInfo(knownId, request.uniqueKey(), true, cached.map(CachedRequest::isHandled).orElse(false), forefront);
        }
        Optional<StoredRequest> existing = backend.getRequest(request.uniqueKey());
        if (existing.isPresent()) {
            recordJournalEntry(Optional.of(tx), List.of(request), forefront, false);
            return new QueueOperationInfo(existing.get().id(), request.uniqueKey(), true, existing.get().handledAt() != null, forefront);
        }
        if (!tx.isOpen()) {
            return addRequest(RequestSource.of(request), forefront);
        }
        StoredRequest snapshot = withoutLifecycle(request.toStored());
        tx.recordJournalEntry(new JournalEntry.RequestQueueEntry(this,
                List.of(new JournalEntry.JournaledRequest(request.url(), request.uniqueKey(), request.label(), Optional.of(snapshot))), forefront, false));
        buffered.put(request.uniqueKey(), snapshot);
        return new QueueOperationInfo(provisionalId, request.uniqueKey(), false, false, forefront);
    }

    private static StoredRequest withoutLifecycle(StoredRequest s) {
        return new StoredRequest(null, s.url(), s.uniqueKey(), s.method(), s.payload(), s.noRetry(), s.retryCount(), s.errorMessages(),
                s.headers(), s.userData(), null, s.loadedUrl());
    }

    @Override
    public void commitJournalEntries(List<JournalEntry> entries) {
        for (boolean forefront : new boolean[] {false, true}) {
            List<StoredRequest> requests = new ArrayList<>();
            for (JournalEntry e : entries) {
                if (e instanceof JournalEntry.RequestQueueEntry rq && rq.forefront() == forefront) {
                    for (JournalEntry.JournaledRequest r : rq.requests()) {
                        r.snapshot().ifPresent(requests::add);
                    }
                }
            }
            if (requests.isEmpty()) {
                continue;
            }
            BatchAddRequestsResult result = backend.addBatchOfRequests(requests, forefront);
            for (ProcessedRequest p : result.processedRequests()) {
                String cacheKey = Hashing.requestId(p.uniqueKey());
                cacheRequest(cacheKey, new QueueOperationInfo(p.requestId(), p.uniqueKey(), p.wasAlreadyPresent(), p.wasAlreadyHandled(), forefront));
                seenCache.add(cacheKey, p.requestId());
            }
            if (!result.unprocessedRequests().isEmpty()) {
                LOG.warn("Some requests were rejected by the request queue while committing a storage transaction and will be skipped. "
                        + "This usually means the request data is malformed. {}", result.unprocessedRequests());
            }
        }
    }

    /** Adds many requests in one backend call. {@code cache} controls whether the LRU is populated. */
    public BatchAddRequestsResult addRequests(List<? extends RequestSource> sources, boolean forefront, boolean cache) {
        Optional<StorageTransaction> tx = StorageTransactions.current();
        List<Request> requests = new ArrayList<>();
        for (RequestSource source : sources) {
            if (source instanceof RequestSource.FromUrlList list) {
                addFetchedRequests(list, fetchRequestsFromUrl(list), forefront);
            } else {
                requests.add(toRequest(source));
            }
        }
        List<ProcessedRequest> processed = new ArrayList<>();
        List<UnprocessedRequest> unprocessed = new ArrayList<>();
        if (tx.isPresent() && tx.get().writePolicy().requestQueue() == StorageWritePolicy.RequestQueueWriteMode.DEFERRED) {
            Map<String, StoredRequest> buffered = bufferedRequests(tx.get());
            for (Request r : requests) {
                QueueOperationInfo info = addRequestDeferred(tx.get(), r, forefront, buffered);
                processed.add(new ProcessedRequest(info.uniqueKey(), info.requestId(), info.wasAlreadyPresent(), info.wasAlreadyHandled()));
            }
            return new BatchAddRequestsResult(processed, unprocessed);
        }
        recordJournalEntry(tx, requests, forefront, true);
        Map<String, Request> toAdd = new LinkedHashMap<>();
        for (Request r : requests) {
            String cacheKey = Hashing.requestId(r.uniqueKey());
            Optional<CachedRequest> cached = requestCache.get(cacheKey);
            String knownId = cached.map(CachedRequest::id).orElseGet(() -> seenCache.get(cacheKey));
            if (knownId != null) {
                r.setId(knownId);
                processed.add(new ProcessedRequest(r.uniqueKey(), knownId, true, cached.map(CachedRequest::isHandled).orElse(false)));
            } else {
                toAdd.putIfAbsent(r.uniqueKey(), r);
            }
        }
        if (toAdd.isEmpty()) {
            return new BatchAddRequestsResult(processed, unprocessed);
        }
        List<StoredRequest> stored = new ArrayList<>(toAdd.size());
        for (Request r : toAdd.values()) {
            stored.add(r.toStored());
        }
        BatchAddRequestsResult result = backend.addBatchOfRequests(stored, forefront);
        unprocessed.addAll(result.unprocessedRequests());
        for (ProcessedRequest p : result.processedRequests()) {
            processed.add(p);
            Request r = toAdd.get(p.uniqueKey());
            if (r != null) {
                r.setId(p.requestId());
            }
            String cacheKey = Hashing.requestId(p.uniqueKey());
            if (cache) {
                cacheRequest(cacheKey, new QueueOperationInfo(p.requestId(), p.uniqueKey(), p.wasAlreadyPresent(), p.wasAlreadyHandled(), forefront));
            }
            seenCache.add(cacheKey, p.requestId());
        }
        return new BatchAddRequestsResult(processed, unprocessed);
    }

    public BatchAddRequestsResult addRequests(List<? extends RequestSource> sources, boolean forefront) {
        return addRequests(sources, forefront, true);
    }

    @Override
    public AddRequestsBatchedResult addRequestsBatched(Iterable<? extends RequestSource> sources, AddRequestsBatchedOptions options) {
        AddRequestsBatchedOptions o = options == null ? AddRequestsBatchedOptions.defaults() : options;
        Iterator<? extends RequestSource> raw = sources.iterator();
        // URL lists are handled right away; everything else flows through the chunker.
        Iterator<RequestSource> items = new Iterator<>() {
            private RequestSource next;

            @Override
            public boolean hasNext() {
                while (next == null && raw.hasNext()) {
                    RequestSource s = raw.next();
                    if (s instanceof RequestSource.FromUrlList) {
                        addRequest(s, o.forefront());
                    } else {
                        next = s;
                    }
                }
                return next != null;
            }

            @Override
            public RequestSource next() {
                if (!hasNext()) {
                    throw new java.util.NoSuchElementException();
                }
                RequestSource s = next;
                next = null;
                return s;
            }
        };
        return BatchedAdds.drain(scope, items, o, (chunk, isInitial) -> {
            BatchAddRequestsResult r = addRequests(chunk, o.forefront(), isInitial);
            if (!r.unprocessedRequests().isEmpty()) {
                LOG.warn("Some requests were rejected by the request queue and will be skipped. This usually means the request data is malformed. {}",
                        r.unprocessedRequests());
            }
            return r.processedRequests();
        }, batches -> {
            inProgressBatchCount.incrementAndGet();
            batches.whenComplete((r, e) -> inProgressBatchCount.decrementAndGet());
        }, LOG);
    }

    public AddRequestsBatchedResult addRequestsBatched(Iterable<? extends RequestSource> sources) {
        return addRequestsBatched(sources, AddRequestsBatchedOptions.defaults());
    }

    private List<RequestOptions> fetchRequestsFromUrl(RequestSource.FromUrlList source) {
        List<RequestOptions> fetched = UrlListDownloader.expand(source, proxyUrl, httpClient);
        if (fetched.isEmpty()) {
            LOG.warn("The fetched list contains no valid URLs. requestsFromUrl={}", source.requestsFromUrl());
        }
        return fetched;
    }

    private List<ProcessedRequest> addFetchedRequests(RequestSource.FromUrlList source, List<RequestOptions> fetched, boolean forefront) {
        List<RequestSource> sources = new ArrayList<>(fetched.size());
        for (RequestOptions o : fetched) {
            sources.add(RequestSource.of(o));
        }
        AddRequestsBatchedResult result = addRequestsBatched(sources, AddRequestsBatchedOptions.builder().forefront(forefront).build());
        LOG.info("Fetched and loaded Requests from a remote resource. requestsFromUrl={} fetchedCount={} importedCount={}",
                source.requestsFromUrl(), fetched.size(), result.addedRequests().size());
        return result.addedRequests();
    }

    // --- fetching / lifecycle ---

    public Optional<Request> getRequest(String uniqueKey) {
        Optional<StorageTransaction> tx = StorageTransactions.current();
        if (tx.isPresent()) {
            StoredRequest buffered = bufferedRequests(tx.get()).get(uniqueKey);
            if (buffered != null) {
                return Optional.of(Request.fromStored(buffered));
            }
        }
        return backend.getRequest(uniqueKey).map(Request::fromStored);
    }

    @Override
    public Optional<Request> fetchNextRequest() {
        Transactions.rejectOperationInTransaction("RequestQueue.fetchNextRequest()",
                "it is part of the crawler request-processing bookkeeping, which a transaction must not affect.");
        if (pausedForMigration) {
            return Optional.empty();
        }
        Optional<StoredRequest> stored = backend.fetchNextRequest();
        if (stored.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Request.fromStored(stored.get()));
        } catch (RuntimeException e) {
            StoredRequest s = stored.get();
            LOG.error("Request {} could not be loaded and is marked as handled: {}", s.url(), e.getMessage());
            List<String> errors = new ArrayList<>(s.errorMessages() == null ? List.of() : s.errorMessages());
            errors.add(String.valueOf(e.getMessage()));
            backend.markRequestAsHandled(new StoredRequest(s.id(), s.url(), s.uniqueKey(), s.method(), s.payload(), s.noRetry(), s.retryCount(),
                    errors, s.headers(), s.userData(), Json.ISO_MILLIS.format(Instant.now()), s.loadedUrl()));
            return Optional.empty();
        }
    }

    @Override
    public Optional<QueueOperationInfo> markRequestAsHandled(Request request) {
        Transactions.rejectOperationInTransaction("RequestQueue.markRequestAsHandled()",
                "it is part of the crawler request-processing bookkeeping, which a transaction must not affect.");
        Objects.requireNonNull(request, "request");
        String cacheKey = Hashing.requestId(request.uniqueKey());
        boolean forefront = requestCache.get(cacheKey).map(CachedRequest::forefront).orElse(false);
        Instant handledAt = request.handledAt().orElseGet(Instant::now);
        request.setHandledAt(handledAt);
        Optional<ProcessedRequest> processed = backend.markRequestAsHandled(request.toStored());
        if (processed.isEmpty()) {
            return Optional.empty();
        }
        ProcessedRequest p = processed.get();
        QueueOperationInfo info = new QueueOperationInfo(p.requestId(), request.uniqueKey(), p.wasAlreadyPresent(), p.wasAlreadyHandled(), forefront);
        cacheRequest(cacheKey, info);
        return Optional.of(info);
    }

    @Override
    public Optional<QueueOperationInfo> reclaimRequest(Request request, boolean forefront) {
        Transactions.rejectOperationInTransaction("RequestQueue.reclaimRequest()",
                "it is part of the crawler request-processing bookkeeping, which a transaction must not affect.");
        Objects.requireNonNull(request, "request");
        Optional<ProcessedRequest> processed = backend.reclaimRequest(request.toStored(), forefront);
        if (processed.isEmpty()) {
            return Optional.empty();
        }
        ProcessedRequest p = processed.get();
        QueueOperationInfo info = new QueueOperationInfo(p.requestId(), request.uniqueKey(), p.wasAlreadyPresent(), p.wasAlreadyHandled(), forefront);
        cacheRequest(Hashing.requestId(request.uniqueKey()), info);
        return Optional.of(info);
    }

    @Override
    public boolean recordPacingSignal(PacingSignal signal) {
        return false;
    }

    public boolean isEmpty() {
        return backend.isEmpty();
    }

    public boolean isFinished() {
        return backend.isFinished();
    }

    @Override
    public Readiness checkReadiness() {
        Optional<StorageTransaction> tx = StorageTransactions.current();
        if (tx.isPresent() && !bufferedRequests(tx.get()).isEmpty()) {
            return Readiness.READY;
        }
        if (!backend.isEmpty()) {
            return Readiness.READY;
        }
        if (inProgressBatchCount.get() > 0) {
            return Readiness.waiting();
        }
        return backend.isFinished() ? Readiness.FINISHED : Readiness.waiting();
    }

    @Override
    public void setExpectedRequestProcessingTime(Duration duration) {
        if (duration == null || duration.compareTo(expectedRequestProcessingTime) <= 0) {
            return;
        }
        expectedRequestProcessingTime = duration;
        backend.setExpectedRequestProcessingTime(duration);
    }

    @Override
    public boolean extendRequestProcessingTime(Request request, Duration extension) {
        if (request.id().isEmpty()) {
            return false;
        }
        return backend.extendRequestProcessingTime(request.id().get(), extension);
    }

    private void cacheRequest(String cacheKey, QueueOperationInfo info) {
        requestCache.remove(cacheKey);
        requestCache.put(cacheKey, new CachedRequest(info.requestId(), info.wasAlreadyHandled(), info.uniqueKey(), info.forefront()));
    }

    public void drop() {
        Transactions.rejectOperationInTransaction("RequestQueue.drop()", null);
        backend.drop();
        scope.storages().removeInstance(this);
    }

    @Override
    public void purge() {
        Transactions.rejectOperationInTransaction("RequestQueue.purge()", null);
        backend.purge();
        requestCache.clear();
        seenCache.clear();
        inProgressBatchCount.set(0);
        expectedRequestProcessingTime = Duration.ZERO;
    }

    /** Number of background batches still landing (for tests and diagnostics). */
    public int inProgressBatchCount() {
        return inProgressBatchCount.get();
    }

    CompletableFuture<Void> noop() {
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public String toString() {
        return "RequestQueue[" + id + (name.map(n -> ", " + n).orElse("")) + "]";
    }
}
