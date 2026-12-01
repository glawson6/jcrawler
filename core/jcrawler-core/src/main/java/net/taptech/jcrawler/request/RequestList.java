package net.taptech.jcrawler.request;

import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.core.Json;
import net.taptech.jcrawler.errors.StateValidationException;
import net.taptech.jcrawler.http.HttpClient;
import net.taptech.jcrawler.storage.KeyValueStore;
import net.taptech.jcrawler.storage.RecordOptions;
import net.taptech.jcrawler.storage.RecoverableState;
import net.taptech.jcrawler.storage.Storages;
import net.taptech.jcrawler.storage.Transactions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * A static, in-memory list of requests whose crawling position (and optionally the requests themselves)
 * is persisted to the key-value store so a crawl can resume after a restart.
 *
 * <p>Ported from packages/core/src/storages/request-list.ts.
 */
public final class RequestList implements RequestLoader {

    private static final Logger LOG = LoggerFactory.getLogger(RequestList.class);
    public static final String STATE_PERSISTENCE_KEY = "CRAWLEE_REQUEST_LIST_STATE";
    public static final String REQUESTS_PERSISTENCE_KEY = "CRAWLEE_REQUEST_LIST_REQUESTS";
    private static final String CONTENT_TYPE_BINARY = "application/octet-stream";

    /** Persisted record shape ({@code nextUniqueKey} may be null). */
    public record RequestListState(long nextIndex, Optional<String> nextUniqueKey, List<String> inProgress) {
        public RequestListState {
            nextUniqueKey = nextUniqueKey == null ? Optional.empty() : nextUniqueKey;
            inProgress = inProgress == null ? List.of() : List.copyOf(inProgress);
        }
    }

    /** Live crawling position. */
    static final class InternalState {
        long nextIndex;
        final Set<String> inProgress = new LinkedHashSet<>();
    }

    /** Options for {@link #open}. */
    public record Options(Optional<Supplier<List<RequestSource>>> sourcesFunction, Optional<String> persistStateKey,
                          Optional<String> persistRequestsKey, Optional<RequestListState> state, boolean keepDuplicateUrls,
                          Optional<HttpClient> httpClient, Optional<String> proxyUrl) {
        public Options {
            sourcesFunction = sourcesFunction == null ? Optional.empty() : sourcesFunction;
            persistStateKey = persistStateKey == null ? Optional.empty() : persistStateKey;
            persistRequestsKey = persistRequestsKey == null ? Optional.empty() : persistRequestsKey;
            state = state == null ? Optional.empty() : state;
            httpClient = httpClient == null ? Optional.empty() : httpClient;
            proxyUrl = proxyUrl == null ? Optional.empty() : proxyUrl;
        }

        public static Options defaults() {
            return builder().build();
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private Supplier<List<RequestSource>> sourcesFunction;
            private String persistStateKey;
            private String persistRequestsKey;
            private RequestListState state;
            private boolean keepDuplicateUrls;
            private HttpClient httpClient;
            private String proxyUrl;

            public Builder sourcesFunction(Supplier<List<RequestSource>> v) { sourcesFunction = v; return this; }
            public Builder persistStateKey(String v) { persistStateKey = v; return this; }
            public Builder persistRequestsKey(String v) { persistRequestsKey = v; return this; }
            public Builder state(RequestListState v) { state = v; return this; }
            public Builder keepDuplicateUrls(boolean v) { keepDuplicateUrls = v; return this; }
            public Builder httpClient(HttpClient v) { httpClient = v; return this; }
            public Builder proxyUrl(String v) { proxyUrl = v; return this; }

            public Options build() {
                return new Options(Optional.ofNullable(sourcesFunction), Optional.ofNullable(persistStateKey), Optional.ofNullable(persistRequestsKey),
                        Optional.ofNullable(state), keepDuplicateUrls, Optional.ofNullable(httpClient), Optional.ofNullable(proxyUrl));
            }
        }
    }

    private final CrawlerScope scope;
    private final List<Request> requests = new ArrayList<>();
    private final Map<String, Integer> uniqueKeyToIndex = new HashMap<>();
    private final List<String> requestsToRetry = new ArrayList<>();
    private final Optional<String> persistStateKey;
    private final Optional<String> persistRequestsKey;
    private final boolean keepDuplicateUrls;
    private final Optional<HttpClient> httpClient;
    private final Optional<String> proxyUrl;
    private final RecoverableState<InternalState> state;
    private KeyValueStore store;
    private boolean initialized;
    private boolean requestsPersisted;

    private RequestList(CrawlerScope scope, Options options) {
        this.scope = scope;
        this.persistStateKey = options.persistStateKey();
        this.persistRequestsKey = options.persistRequestsKey();
        this.keepDuplicateUrls = options.keepDuplicateUrls();
        this.httpClient = options.httpClient();
        this.proxyUrl = options.proxyUrl();
        String stateKey = persistStateKey.orElse(STATE_PERSISTENCE_KEY);
        this.state = RecoverableState.<InternalState>builder()
                .scope(scope)
                .persistStateKey(stateKey)
                .persistenceEnabled(persistStateKey.isPresent())
                .defaultState(() -> options.state().map(s -> decode(s, stateKey)).orElseGet(InternalState::new))
                .serialize(this::encode)
                .deserialize(o -> decode(parseState(o, stateKey), stateKey))
                .build();
    }

    // --- open ---

    public static RequestList open(CrawlerScope scope, String name, List<? extends RequestSource> sources) {
        return open(scope, name, sources, Options.defaults());
    }

    /**
     * Opens and initializes a list. A {@code name} enables persistence under
     * {@code CRAWLEE_REQUEST_LIST_STATE_<name>} and {@code CRAWLEE_REQUEST_LIST_REQUESTS_<name>}.
     */
    public static RequestList open(CrawlerScope scope, String name, List<? extends RequestSource> sources, Options options) {
        Objects.requireNonNull(scope, "scope");
        Options o = options == null ? Options.defaults() : options;
        if (name != null && !name.isBlank()) {
            o = new Options(o.sourcesFunction(), Optional.of(STATE_PERSISTENCE_KEY + "_" + name), Optional.of(REQUESTS_PERSISTENCE_KEY + "_" + name),
                    o.state(), o.keepDuplicateUrls(), o.httpClient(), o.proxyUrl());
        }
        if ((sources == null || sources.isEmpty()) && o.sourcesFunction().isEmpty() && sources == null) {
            throw new IllegalArgumentException("At least one of \"sources\" or \"sourcesFunction\" must be provided.");
        }
        RequestList list = new RequestList(scope, o);
        list.initialize(sources == null ? List.of() : sources, o.sourcesFunction());
        return list;
    }

    private void initialize(List<? extends RequestSource> sources, Optional<Supplier<List<RequestSource>>> sourcesFunction) {
        Storages.purgeDefaultStorages(scope, true);
        byte[] persisted = null;
        if (persistRequestsKey.isPresent()) {
            Optional<Object> value = Transactions.withDirectStorageAccess(() -> store().getValue(persistRequestsKey.get()));
            if (value.isPresent() && value.get() instanceof byte[] b) {
                persisted = b;
                LOG.debug("Loaded requests from key value store using the persistRequestsKey.");
            }
        }
        if (persisted != null) {
            addPersistedRequests(persisted);
        } else {
            addRequestsFromSources(sources, sourcesFunction);
        }
        state.initialize();
        requestsToRetry.addAll(state.currentValue().inProgress);
        initialized = true;
        if (persistRequestsKey.isPresent() && !requestsPersisted) {
            persistRequests();
        }
    }

    private KeyValueStore store() {
        if (store == null) {
            store = Transactions.withDirectStorageAccess(() -> KeyValueStore.open(scope, (net.taptech.jcrawler.storage.StorageIdentifier) null));
        }
        return store;
    }

    private void addPersistedRequests(byte[] gzipped) {
        requestsPersisted = true;
        for (StoredRequest s : deserializeRequests(gzipped)) {
            addRequest(RequestSource.of(Request.fromStored(s)), true);
        }
    }

    private void addRequestsFromSources(List<? extends RequestSource> sources, Optional<Supplier<List<RequestSource>>> sourcesFunction) {
        for (RequestSource source : sources) {
            if (source instanceof RequestSource.FromUrlList list) {
                List<RequestOptions> fetched = UrlListDownloader.expand(list, proxyUrl, httpClient);
                int before = requests.size();
                for (RequestOptions o : fetched) {
                    addRequest(RequestSource.of(o), false);
                }
                LOG.info("Fetched and loaded Requests from a remote resource. requestsFromUrl={} fetchedCount={} importedCount={}",
                        list.requestsFromUrl(), fetched.size(), requests.size() - before);
            } else {
                addRequest(source, false);
            }
        }
        if (sourcesFunction.isPresent()) {
            List<RequestSource> fromFunction;
            try {
                fromFunction = sourcesFunction.get().get();
            } catch (RuntimeException e) {
                throw new IllegalStateException("Loading requests with sourcesFunction failed.\nCause: " + e.getMessage(), e);
            }
            for (RequestSource s : fromFunction) {
                addRequest(s, false);
            }
        }
    }

    private void addRequest(RequestSource source, boolean fromPersisted) {
        Request request;
        boolean hasUniqueKey;
        switch (source) {
            case RequestSource.Url u -> {
                request = Request.of(u.url());
                hasUniqueKey = false;
            }
            case RequestSource.Options o -> {
                hasUniqueKey = o.options().uniqueKey().isPresent();
                request = new Request(o.options());
            }
            case RequestSource.Ready r -> {
                request = r.request();
                hasUniqueKey = true;
            }
            case RequestSource.FromUrlList f -> throw new IllegalArgumentException("requestsFromUrl must be expanded first");
        }
        if (keepDuplicateUrls && !hasUniqueKey && !fromPersisted) {
            request = new Request(RequestOptions.builder(request.url()).uniqueKey(request.uniqueKey() + "-" + requests.size())
                    .method(request.method()).headers(request.headers()).userData(request.userData()).noRetry(request.noRetry()).build());
        }
        String uniqueKey = request.uniqueKey();
        if (uniqueKey == null || uniqueKey.isEmpty()) {
            throw new IllegalArgumentException("Request object's uniqueKey must be a non-empty string");
        }
        if (!uniqueKeyToIndex.containsKey(uniqueKey)) {
            uniqueKeyToIndex.put(uniqueKey, requests.size());
            requests.add(request);
        } else if (keepDuplicateUrls) {
            LOG.warn("Duplicate uniqueKey: {} found while the keepDuplicateUrls option was set. Check your sources' unique keys.", uniqueKey);
        }
    }

    // --- state codec ---

    private RequestListState encode(InternalState s) {
        Optional<String> nextKey = s.nextIndex < requests.size() ? Optional.of(requests.get((int) s.nextIndex).uniqueKey()) : Optional.empty();
        return new RequestListState(s.nextIndex, nextKey, new ArrayList<>(s.inProgress));
    }

    private static RequestListState parseState(Object o, String key) {
        try {
            if (o instanceof Map<?, ?> m) {
                Object next = m.get("nextIndex");
                Object nextKey = m.get("nextUniqueKey");
                Object inProgress = m.get("inProgress");
                List<String> ip = new ArrayList<>();
                if (inProgress instanceof List<?> l) {
                    for (Object x : l) {
                        ip.add(String.valueOf(x));
                    }
                } else if (inProgress instanceof Map<?, ?> legacy) {
                    for (Object k : legacy.keySet()) {
                        ip.add(String.valueOf(k));
                    }
                }
                return new RequestListState(((Number) next).longValue(), Optional.ofNullable(nextKey instanceof String s ? s : null), ip);
            }
            return Json.mapper().convertValue(o, RequestListState.class);
        } catch (RuntimeException e) {
            throw new StateValidationException("Persisted state under key '" + key + "' is invalid: " + e.getMessage());
        }
    }

    private InternalState decode(RequestListState record, String key) {
        if (record.nextIndex() > requests.size()) {
            throw new StateValidationException("The state object is not consistent with RequestList, too few requests loaded.");
        }
        if (record.nextIndex() < requests.size()
                && !requests.get((int) record.nextIndex()).uniqueKey().equals(record.nextUniqueKey().orElse(null))) {
            throw new StateValidationException("The state object is not consistent with RequestList the order of URLs seems to have changed.");
        }
        InternalState s = new InternalState();
        s.nextIndex = record.nextIndex();
        List<String> drop = new ArrayList<>();
        for (String uniqueKey : record.inProgress()) {
            Integer index = uniqueKeyToIndex.get(uniqueKey);
            if (index == null) {
                throw new StateValidationException("The state object is not consistent with RequestList. Unknown uniqueKey is present in the state.");
            }
            if (index >= record.nextIndex()) {
                drop.add(uniqueKey);
            } else {
                s.inProgress.add(uniqueKey);
            }
        }
        if (!drop.isEmpty()) {
            LOG.warn("RequestList's in-progress field is not consistent, skipping invalid in-progress entries: {}", drop);
        }
        return s;
    }

    // --- persistence of requests ---

    static byte[] serializeRequests(List<Request> requests) {
        List<StoredRequest> stored = new ArrayList<>(requests.size());
        for (Request r : requests) {
            stored.add(r.toStored());
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(bytes)) {
            gz.write(Json.stringify(stored).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    static List<StoredRequest> deserializeRequests(byte[] gzipped) {
        try (GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(gzipped))) {
            String json = new String(gz.readAllBytes(), StandardCharsets.UTF_8);
            return Json.mapper().readValue(json, Json.mapper().getTypeFactory().constructCollectionType(List.class, StoredRequest.class));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void persistRequests() {
        byte[] serialized = serializeRequests(requests);
        Transactions.withDirectStorageAccess(() -> {
            store().setValue(persistRequestsKey.get(), serialized, RecordOptions.contentType(CONTENT_TYPE_BINARY));
            return null;
        });
        requestsPersisted = true;
    }

    public boolean areRequestsPersisted() {
        return requestsPersisted;
    }

    // --- RequestLoader ---

    private void ensureInitialized() {
        if (!initialized) {
            throw new IllegalStateException("RequestList is not initialized; open it with RequestList.open() before using it!");
        }
    }

    public synchronized void persistState() {
        if (persistStateKey.isEmpty()) {
            throw new IllegalStateException("Cannot persist state. options.persistStateKey is not set.");
        }
        try {
            state.persistState();
        } catch (RuntimeException e) {
            LOG.error("Attempted to persist state, but failed.", e);
        }
    }

    public synchronized void teardown() {
        state.teardown();
    }

    public synchronized RequestListState getState() {
        ensureInitialized();
        return encode(state.currentValue());
    }

    /** Unique keys currently in progress (read-only snapshot). */
    public synchronized Set<String> inProgress() {
        return new LinkedHashSet<>(state.currentValue().inProgress);
    }

    /** All loaded requests (read-only). */
    public List<Request> requests() {
        return Collections.unmodifiableList(requests);
    }

    @Override
    public synchronized Readiness checkReadiness() {
        ensureInitialized();
        InternalState s = state.currentValue();
        if (!requestsToRetry.isEmpty() || s.nextIndex < requests.size()) {
            return Readiness.READY;
        }
        return s.inProgress.isEmpty() ? Readiness.FINISHED : Readiness.waiting();
    }

    @Override
    public synchronized Optional<Request> fetchNextRequest() {
        ensureInitialized();
        if (!requestsToRetry.isEmpty()) {
            String uniqueKey = requestsToRetry.remove(0);
            return Optional.of(requests.get(uniqueKeyToIndex.get(uniqueKey)));
        }
        InternalState s = state.currentValue();
        if (s.nextIndex < requests.size()) {
            Request r = requests.get((int) s.nextIndex);
            s.inProgress.add(r.uniqueKey());
            s.nextIndex++;
            return Optional.of(r);
        }
        return Optional.empty();
    }

    @Override
    public synchronized Optional<QueueOperationInfo> markRequestAsHandled(Request request) {
        String uniqueKey = request.uniqueKey();
        if (uniqueKey == null || uniqueKey.isEmpty()) {
            throw new IllegalArgumentException("Request object's uniqueKey must be a non-empty string");
        }
        if (!state.currentValue().inProgress.contains(uniqueKey)) {
            throw new IllegalStateException("The request is not being processed (uniqueKey: " + uniqueKey + ")");
        }
        ensureInitialized();
        state.currentValue().inProgress.remove(uniqueKey);
        return Optional.empty();
    }

    @Override
    public synchronized long getTotalCount() {
        ensureInitialized();
        return requests.size();
    }

    @Override
    public synchronized long getPendingCount() {
        ensureInitialized();
        InternalState s = state.currentValue();
        return requests.size() - (s.nextIndex - s.inProgress.size());
    }

    @Override
    public synchronized long getHandledCount() {
        ensureInitialized();
        InternalState s = state.currentValue();
        return s.nextIndex - s.inProgress.size();
    }

    public RequestManager toTandem(RequestManager manager) {
        return new RequestManagerTandem(this, manager == null ? RequestQueue.open(scope) : manager);
    }

    public RequestManager toTandem() {
        return new RequestManagerTandem(this, () -> RequestQueue.open(scope));
    }
}
