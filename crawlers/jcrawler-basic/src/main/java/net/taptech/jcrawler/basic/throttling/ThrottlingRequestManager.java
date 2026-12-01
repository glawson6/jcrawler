package net.taptech.jcrawler.basic.throttling;

import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.request.AddRequestsBatchedOptions;
import net.taptech.jcrawler.request.AddRequestsBatchedResult;
import net.taptech.jcrawler.request.BatchedAdds;
import net.taptech.jcrawler.request.PacingScope;
import net.taptech.jcrawler.request.PacingSignal;
import net.taptech.jcrawler.request.ProcessedRequest;
import net.taptech.jcrawler.request.QueueOperationInfo;
import net.taptech.jcrawler.request.Readiness;
import net.taptech.jcrawler.request.Request;
import net.taptech.jcrawler.request.RequestManager;
import net.taptech.jcrawler.request.RequestQueue;
import net.taptech.jcrawler.request.RequestSource;
import net.taptech.jcrawler.storage.RecoverableState;
import net.taptech.jcrawler.storage.StorageIdentifier;
import net.taptech.jcrawler.utils.url.Urls;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.IDN;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * A request manager wrapping another one and pacing requests per domain. Requests for a throttled domain are
 * routed into a queue of their own when added; each throttled domain has two clocks (429 backoff and crawl
 * delay) and may be dispatched to once both have run out. {@link #fetchNextRequest()} never blocks: it returns
 * empty while every remaining request belongs to a throttled domain and {@link #checkReadiness()} reports when
 * the earliest comes due.
 *
 * <p>Ported from packages/basic-crawler/src/internals/throttling-request-manager.ts.
 */
public final class ThrottlingRequestManager implements RequestManager {

    private static final Logger LOG = LoggerFactory.getLogger(ThrottlingRequestManager.class);
    private static final AtomicInteger NEXT_ID = new AtomicInteger();
    public static final String PERSIST_STATE_KEY = "CRAWLEE_THROTTLED_DOMAINS";
    /** How many requests one fetch may move out of the wrapped manager before giving up. */
    public static final int MAX_INNER_MIGRATIONS = 1000;

    public record Options(
            Optional<String> id,
            Optional<Supplier<RequestManager>> inner,
            List<String> domains,
            boolean throttleAllDomains,
            Duration minCrawlDelay,
            PacingScope throttleBy,
            int maxThrottledDomains,
            Duration baseDelay,
            Duration maxDelay,
            Duration maxDomainStall,
            Optional<String> persistStateKey,
            Optional<Function<StorageIdentifier, RequestManager>> requestManagerOpener) {

        public Options {
            id = id == null ? Optional.empty() : id;
            inner = inner == null ? Optional.empty() : inner;
            domains = domains == null ? List.of() : List.copyOf(domains);
            if (!throttleAllDomains && domains.isEmpty()) {
                throw new IllegalArgumentException("Expected `domains` to be a non-empty list of hostnames, or allDomains()");
            }
            for (String d : domains) {
                if (d == null || d.isEmpty()) {
                    throw new IllegalArgumentException("Expected `domains` to contain non-empty strings");
                }
            }
            minCrawlDelay = minCrawlDelay == null ? Duration.ZERO : minCrawlDelay;
            if (minCrawlDelay.isNegative()) throw new IllegalArgumentException("minCrawlDelay must be >= 0");
            throttleBy = throttleBy == null ? PacingScope.HOSTNAME : throttleBy;
            if (maxThrottledDomains <= 0) throw new IllegalArgumentException("maxThrottledDomains must be > 0");
            baseDelay = baseDelay == null ? Duration.ofSeconds(2) : baseDelay;
            maxDelay = maxDelay == null ? Duration.ofSeconds(60) : maxDelay;
            maxDomainStall = maxDomainStall == null ? Duration.ofSeconds(900) : maxDomainStall;
            if (!baseDelay.isPositive() || !maxDelay.isPositive() || !maxDomainStall.isPositive()) {
                throw new IllegalArgumentException("baseDelay, maxDelay and maxDomainStall must be > 0");
            }
            persistStateKey = persistStateKey == null ? Optional.empty() : persistStateKey;
            if (persistStateKey.isPresent() && persistStateKey.get().isEmpty()) throw new IllegalArgumentException("persistStateKey must not be empty");
            requestManagerOpener = requestManagerOpener == null ? Optional.empty() : requestManagerOpener;
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private String id;
            private Supplier<RequestManager> inner;
            private List<String> domains = List.of();
            private boolean throttleAllDomains;
            private Duration minCrawlDelay = Duration.ZERO;
            private PacingScope throttleBy = PacingScope.HOSTNAME;
            private int maxThrottledDomains = 100;
            private Duration baseDelay = Duration.ofSeconds(2);
            private Duration maxDelay = Duration.ofSeconds(60);
            private Duration maxDomainStall = Duration.ofSeconds(900);
            private String persistStateKey;
            private Function<StorageIdentifier, RequestManager> requestManagerOpener;

            public Builder id(String v) { id = v; return this; }
            public Builder inner(RequestManager v) { inner = () -> v; return this; }
            public Builder inner(Supplier<RequestManager> v) { inner = v; return this; }
            public Builder domains(List<String> v) { domains = v; throttleAllDomains = false; return this; }
            public Builder domains(String... v) { return domains(List.of(v)); }
            /** Crawlee's {@code domains: 'all'}. */
            public Builder allDomains() { throttleAllDomains = true; domains = List.of(); return this; }
            public Builder minCrawlDelay(Duration v) { minCrawlDelay = v; return this; }
            public Builder throttleBy(PacingScope v) { throttleBy = v; return this; }
            public Builder maxThrottledDomains(int v) { maxThrottledDomains = v; return this; }
            public Builder baseDelay(Duration v) { baseDelay = v; return this; }
            public Builder maxDelay(Duration v) { maxDelay = v; return this; }
            public Builder maxDomainStall(Duration v) { maxDomainStall = v; return this; }
            public Builder persistStateKey(String v) { persistStateKey = v; return this; }
            public Builder requestManagerOpener(Function<StorageIdentifier, RequestManager> v) { requestManagerOpener = v; return this; }

            public Options build() {
                return new Options(Optional.ofNullable(id), Optional.ofNullable(inner), domains, throttleAllDomains, minCrawlDelay,
                        throttleBy, maxThrottledDomains, baseDelay, maxDelay, maxDomainStall, Optional.ofNullable(persistStateKey),
                        Optional.ofNullable(requestManagerOpener));
            }
        }
    }

    /** Per-domain clocks. Guarded by {@link #lock}. */
    static final class DomainState {
        final String domain;
        /** Earliest dispatch time imposed by 429 backoff (epoch millis). */
        long backoffUntil;
        /** Earliest dispatch time imposed by the crawl delay (epoch millis). */
        long crawlDelayUntil;
        /** After this, an incoming 429 is a fresh burst rather than a continuation. */
        long backoffDecaysAt;
        int consecutive429Count;
        /** The robots.txt Crawl-delay, in millis, if declared. */
        Long declaredCrawlDelayMillis;
        /** When the current unbroken run of 429s began, or 0. */
        long rateLimitedSince;
        /** When this domain last answered 429, or 0. */
        long lastRateLimitedAt;

        DomainState(String domain) {
            this.domain = domain;
        }

        long throttledUntil() {
            return Math.max(backoffUntil, crawlDelayUntil);
        }

        boolean isStalling(long now, long maxStallMillis) {
            return rateLimitedSince != 0 && now - lastRateLimitedAt <= maxStallMillis && now - rateLimitedSince > maxStallMillis;
        }

        long crawlDelayMillis(long minCrawlDelayMillis) {
            return Math.max(declaredCrawlDelayMillis == null ? 0 : declaredCrawlDelayMillis, minCrawlDelayMillis);
        }
    }

    private final CrawlerScope scope;
    private final Options options;
    private final String id;
    private final String persistStateKey;
    private final long baseDelayMillis;
    private final long maxDelayMillis;
    private final long maxDomainStallMillis;
    private final long maxThrottledDomains;
    private final boolean throttlesEveryDomain;
    private final PacingScope throttleBy;
    private final Supplier<RequestManager> innerFactory;
    private final Function<StorageIdentifier, RequestManager> requestManagerOpener;

    private final ReentrantLock lock = new ReentrantLock();
    private final Object subManagerLock = new Object();
    private volatile long minCrawlDelayMillis;
    private volatile RequestManager resolvedInner;
    private final Map<String, RequestManager> subManagers = new LinkedHashMap<>();
    private final Map<String, DomainState> domainStates = new LinkedHashMap<>();
    private final Set<String> listedDomains = new LinkedHashSet<>();
    private final RecoverableState<List<String>> discoveredDomains;
    private final Set<String> inFlightFromInner = new HashSet<>();
    private final Set<String> warnedAbout = new HashSet<>();
    private boolean subManagersReady;
    private int inProgressBatchCount;
    private int migratedFromInner;
    private Duration expectedRequestProcessingTime;

    public ThrottlingRequestManager(Options options, CrawlerScope scope) {
        this.scope = scope;
        this.options = options;
        this.id = options.id().orElseGet(() -> String.valueOf(NEXT_ID.getAndIncrement()));
        this.persistStateKey = options.persistStateKey().orElse(PERSIST_STATE_KEY + "_" + id);
        this.baseDelayMillis = options.baseDelay().toMillis();
        this.maxDelayMillis = options.maxDelay().toMillis();
        this.maxDomainStallMillis = options.maxDomainStall().toMillis();
        this.minCrawlDelayMillis = options.minCrawlDelay().toMillis();
        this.maxThrottledDomains = options.maxThrottledDomains();
        this.throttlesEveryDomain = options.throttleAllDomains();
        this.throttleBy = options.throttleBy();
        this.requestManagerOpener = options.requestManagerOpener()
                .orElse(identifier -> RequestQueue.open(scope, identifier));
        this.innerFactory = options.inner().orElse(() -> requestManagerOpener.apply(StorageIdentifier.defaultStorage()));
        this.discoveredDomains = RecoverableState.<List<String>>builder()
                .scope(scope)
                .persistStateKey(persistStateKey)
                .persistenceEnabled(throttlesEveryDomain)
                .defaultState(ArrayList::new)
                .serialize(list -> new ArrayList<>(list))
                .deserialize(ThrottlingRequestManager::readDomainList)
                .build();
        this.discoveredDomains.reset();
        for (String domain : options.domains()) {
            String hostname;
            try {
                hostname = new URI("http://" + domain).getHost();
            } catch (Exception e) {
                hostname = null;
            }
            if (hostname == null) {
                throw new IllegalArgumentException("\"" + domain + "\" is not a valid hostname. The `domains` option takes bare hostnames such as "
                        + "\"example.com\"; an IPv6 address has to be bracketed, as in \"[::1]\".");
            }
            String key = domainKey(hostname);
            listedDomains.add(key);
            domainStates.put(key, new DomainState(key));
        }
    }

    private static List<String> readDomainList(Object raw) {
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

    public String id() {
        return id;
    }

    public String persistStateKey() {
        return persistStateKey;
    }

    /** The wrapped manager, if already resolved (reading never forces a lazy one open). */
    public Optional<RequestManager> innerManager() {
        return Optional.ofNullable(resolvedInner);
    }

    /** Sub-queue alias for a domain key. */
    public String subQueueAlias(String domain) {
        return "throttled-" + encode(id).replace("-", "%2D") + "-" + encode(domain);
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20").replace("*", "%2A").replace("%7E", "~");
    }

    // --- domain keys ---

    static String normalizeHostname(String hostname) {
        String h = hostname.toLowerCase(Locale.ROOT);
        if (h.endsWith(".") && h.length() > 1) {
            h = h.substring(0, h.length() - 1);
        }
        if (!h.startsWith("[")) {
            try {
                h = IDN.toASCII(h, IDN.ALLOW_UNASSIGNED).toLowerCase(Locale.ROOT);
            } catch (IllegalArgumentException ignored) {
                // keep as is
            }
        }
        return h;
    }

    /** The key a URL's requests are grouped under: one delay clock and one sub-queue per key. */
    String domainKey(String hostname) {
        String normalized = normalizeHostname(hostname);
        if (throttleBy == PacingScope.HOSTNAME) {
            return normalized;
        }
        if (normalized.startsWith("[") || normalized.matches("[0-9.]+")) {
            return normalized;
        }
        String registrable = Urls.registrableDomain(normalized);
        return registrable == null || registrable.isEmpty() ? normalized : registrable;
    }

    private String extractDomain(String url) {
        try {
            String host = URI.create(url).getHost();
            if (host == null) {
                return "";
            }
            return domainKey(host);
        } catch (RuntimeException e) {
            return "";
        }
    }

    private boolean throttlingEnabled() {
        return !listedDomains.isEmpty() || throttlesEveryDomain;
    }

    private boolean isThrottledDomain(String domain) {
        return !domain.isEmpty() && (listedDomains.contains(domain) || throttlesEveryDomain);
    }

    // --- managers ---

    private RequestManager getInner() {
        RequestManager inner = resolvedInner;
        if (inner == null) {
            synchronized (subManagerLock) {
                if (resolvedInner == null) {
                    resolvedInner = innerFactory.get();
                    Duration hint;
                    lock.lock();
                    try {
                        hint = expectedRequestProcessingTime;
                    } finally {
                        lock.unlock();
                    }
                    if (hint != null) {
                        resolvedInner.setExpectedRequestProcessingTime(hint);
                    }
                }
                inner = resolvedInner;
            }
        }
        return inner;
    }

    private void ensureSubManagers() {
        synchronized (subManagerLock) {
            if (subManagersReady) {
                return;
            }
            List<String> known = new ArrayList<>(listedDomains);
            if (throttlesEveryDomain) {
                List<String> persisted = discoveredDomains.initialize();
                for (String d : persisted) {
                    if (!known.contains(d)) {
                        known.add(d);
                    }
                }
            }
            for (String domain : known) {
                subManagerFor(domain);
            }
            subManagersReady = true;
        }
    }

    /** Opens the domain's sub-queue, or returns the one already opened. */
    private RequestManager subManagerFor(String domain) {
        synchronized (subManagerLock) {
            RequestManager existing = subManagers.get(domain);
            if (existing != null) {
                return existing;
            }
            RequestManager opened = requestManagerOpener.apply(StorageIdentifier.alias(subQueueAlias(domain)));
            subManagers.put(domain, opened);
            lock.lock();
            try {
                ensureDomainState(domain);
            } finally {
                lock.unlock();
            }
            return opened;
        }
    }

    private DomainState ensureDomainState(String domain) {
        return domainStates.computeIfAbsent(domain, DomainState::new);
    }

    private Optional<RequestManager> subManager(String domain) {
        synchronized (subManagerLock) {
            return Optional.ofNullable(subManagers.get(domain));
        }
    }

    private List<RequestManager> getSubManagers() {
        ensureSubManagers();
        synchronized (subManagerLock) {
            return new ArrayList<>(subManagers.values());
        }
    }

    /**
     * The manager that owns a URL's requests, opening a sub-queue for its domain when every domain is throttled
     * and this is the first time it is seen. Empty when {@code maxThrottledDomains} leaves no room.
     */
    private Optional<RequestManager> selectManager(String url) {
        ensureSubManagers();
        String domain = extractDomain(url);
        if (!isThrottledDomain(domain)) {
            return Optional.of(getInner());
        }
        if (!listedDomains.contains(domain)) {
            synchronized (subManagerLock) {
                List<String> discovered = discoveredDomains.currentValue();
                if (!discovered.contains(domain)) {
                    if (discovered.size() >= maxThrottledDomains) {
                        return Optional.empty();
                    }
                    discovered.add(domain);
                    // Written before the request lands in the sub-queue: a crash in between would otherwise strand it.
                    discoveredDomains.persistState();
                }
            }
        }
        return Optional.of(subManagerFor(domain));
    }

    private RequestManager selectManagerOrThrow(String url) {
        return selectManager(url).orElseThrow(() -> throttledDomainLimitError(List.of(extractDomain(url))));
    }

    private ThrottledDomainLimitException throttledDomainLimitError(List<String> domains) {
        String first = domains.get(0);
        List<String> rest = domains.subList(1, domains.size());
        List<String> named = rest.subList(0, Math.min(10, rest.size()));
        String ellipsis = rest.size() > named.size() ? ", ..." : "";
        String others = rest.isEmpty() ? "" : " (and " + rest.size() + " other new domain(s): " + String.join(", ", named) + ellipsis + ")";
        return new ThrottledDomainLimitException("Refusing to throttle \"" + first + "\"" + others + ": " + maxThrottledDomains
                + " domains are already being throttled (`maxThrottledDomains`). Each of them holds a request queue of its own, so a crawl "
                + "that keeps discovering new domains will bury the storage backend in them. Narrow the crawl down, pace it with "
                + "`maxRequestsPerMinute` instead, or raise `maxThrottledDomains` if you are prepared to pay for it.");
    }

    private void warnOnce(String key, String message) {
        boolean first;
        lock.lock();
        try {
            first = warnedAbout.add(key);
        } finally {
            lock.unlock();
        }
        if (first) {
            LOG.warn(message);
        }
    }

    private void warnIfNotRoutable(RequestSource source) {
        if (source instanceof RequestSource.FromUrlList && throttlingEnabled()) {
            warnOnce("urlListNotRouted", "Requests loaded via `requestsFromUrl` cannot be routed to a per-domain queue, because their URLs "
                    + "are not known at insertion time. They will be added to the inner request manager and will not be throttled, "
                    + "even if they belong to a configured domain.");
        }
    }

    private static String urlOf(RequestSource source) {
        return switch (source) {
            case RequestSource.Url u -> u.url();
            case RequestSource.Options o -> o.options().url();
            case RequestSource.Ready r -> r.request().url();
            case RequestSource.FromUrlList f -> "";
        };
    }

    // --- pacing signals ---

    @Override
    public boolean recordPacingSignal(PacingSignal signal) {
        return switch (signal) {
            case PacingSignal.MinIntervalEverywhere e -> recordEverywhereFloor(e.interval(), e.scope());
            case PacingSignal.RateLimited r -> {
                assertScopeHonourable(r.scope());
                yield recordRateLimit(r.url(), r.retryAfter());
            }
            case PacingSignal.MinInterval m -> {
                assertScopeHonourable(Optional.ofNullable(m.scope()));
                yield recordDeclaredInterval(m.url(), m.interval());
            }
        };
    }

    private boolean recordEverywhereFloor(Duration interval, PacingScope scopeOfSignal) {
        if (!throttlingEnabled()) {
            return false;
        }
        assertScopeHonourable(Optional.ofNullable(scopeOfSignal));
        if (!throttlesEveryDomain) {
            throw new IllegalArgumentException("Cannot honour a crawl-delay floor covering every domain: this manager only paces the domains "
                    + "it was given (" + String.join(", ", listedDomains) + "), so everything else would run unpaced. Use allDomains() to "
                    + "pace whatever the crawl encounters, or declare the floor on this manager yourself via `minCrawlDelay`.");
        }
        minCrawlDelayMillis = Math.max(minCrawlDelayMillis, interval.toMillis());
        LOG.debug("Crawl-delay floor for every domain set to {}s", minCrawlDelayMillis / 1000.0);
        return true;
    }

    private void assertScopeHonourable(Optional<PacingScope> scopeOfSignal) {
        if (scopeOfSignal.isEmpty() || scopeOfSignal.get() == throttleBy) {
            return;
        }
        if (scopeOfSignal.get() == PacingScope.HOSTNAME && throttleBy == PacingScope.REGISTRABLE_DOMAIN) {
            LOG.debug("Applying a pacing signal scoped to \"hostname\" across the whole registrable domain, because that is how this "
                    + "manager groups requests (`throttleBy`). Sibling subdomains are paced with it.");
            return;
        }
        throw new IllegalArgumentException("Cannot honour a pacing signal scoped to \"" + scopeOfSignal.get().value() + "\": this manager groups "
                + "requests by \"" + throttleBy.value() + "\" and holds one request queue per group, so that is the widest scope it can hold "
                + "back at once. Applying the signal anyway would leave part of what it covers unpaced. Set `throttleBy` to REGISTRABLE_DOMAIN "
                + "to group requests that way.");
    }

    private boolean recordRateLimit(String url, Optional<Duration> retryAfter) {
        lock.lock();
        try {
            DomainState state = domainStates.get(extractDomain(url));
            if (state == null) {
                return false;
            }
            long now = System.currentTimeMillis();
            state.lastRateLimitedAt = now;
            if (state.rateLimitedSince == 0) {
                state.rateLimitedSince = now;
            }
            // Requests already in flight all come back 429; only the first advances the backoff.
            if (now < state.backoffUntil) {
                return true;
            }
            if (now >= state.backoffDecaysAt) {
                state.consecutive429Count = 0;
            }
            state.consecutive429Count++;
            boolean waitGiven = retryAfter.isPresent();
            long delay = waitGiven ? retryAfter.get().toMillis() : (long) (baseDelayMillis * Math.pow(2, state.consecutive429Count - 1));
            if (delay > maxDelayMillis) {
                LOG.warn("Capping {} delay of {}s for domain \"{}\" to maxDelay ({}s); the domain may continue to rate-limit. Consider increasing maxDelay if this recurs.",
                        waitGiven ? "requested wait" : "exponential backoff", delay / 1000.0, state.domain, maxDelayMillis / 1000.0);
                delay = maxDelayMillis;
            }
            state.backoffUntil = now + delay;
            state.backoffDecaysAt = state.backoffUntil + delay;
            LOG.info("Rate limit (429) detected for domain \"{}\" (consecutive: {}, delay: {}s)", state.domain, state.consecutive429Count, delay / 1000.0);
            return true;
        } finally {
            lock.unlock();
        }
    }

    private boolean recordDeclaredInterval(String url, Duration interval) {
        String domain = extractDomain(url);
        if (!isThrottledDomain(domain)) {
            return false;
        }
        lock.lock();
        try {
            DomainState state = ensureDomainState(domain);
            if (state.declaredCrawlDelayMillis == null) {
                state.declaredCrawlDelayMillis = interval.toMillis();
                LOG.debug("Set crawl-delay for domain \"{}\" to {}s", state.domain, interval.toMillis() / 1000.0);
            }
            return true;
        } finally {
            lock.unlock();
        }
    }

    private void recordProgress(String url) {
        lock.lock();
        try {
            DomainState state = domainStates.get(extractDomain(url));
            if (state != null) {
                state.rateLimitedSince = 0;
                state.consecutive429Count = 0;
            }
        } finally {
            lock.unlock();
        }
    }

    // --- RequestManager ---

    @Override
    public QueueOperationInfo addRequest(RequestSource source, boolean forefront) {
        warnIfNotRoutable(source);
        return selectManagerOrThrow(urlOf(source)).addRequest(source, forefront);
    }

    @Override
    public AddRequestsBatchedResult addRequestsBatched(Iterable<? extends RequestSource> sources, AddRequestsBatchedOptions options) {
        ensureSubManagers();
        BatchedAdds.ChunkProcessor processChunk = (chunk, isInitial) -> {
            Map<RequestManager, List<RequestSource>> byManager = new LinkedHashMap<>();
            Set<String> overflowing = new LinkedHashSet<>();
            for (RequestSource source : chunk) {
                warnIfNotRoutable(source);
                String url = urlOf(source);
                Optional<RequestManager> manager = selectManager(url);
                if (manager.isEmpty()) {
                    overflowing.add(extractDomain(url));
                    continue;
                }
                byManager.computeIfAbsent(manager.get(), m -> new ArrayList<>()).add(source);
            }
            List<ProcessedRequest> added = new ArrayList<>();
            for (Map.Entry<RequestManager, List<RequestSource>> e : byManager.entrySet()) {
                AddRequestsBatchedResult result = e.getKey().addRequestsBatched(e.getValue(), AddRequestsBatchedOptions.builder()
                        .forefront(options.forefront())
                        .batchSize(e.getValue().size())
                        .waitForAllRequestsToBeAdded(true)
                        .build());
                added.addAll(result.addedRequests());
            }
            if (!overflowing.isEmpty()) {
                throw throttledDomainLimitError(new ArrayList<>(overflowing));
            }
            return added;
        };
        return BatchedAdds.drain(scope, sources.iterator(), options, processChunk, future -> {
            lock.lock();
            try {
                inProgressBatchCount++;
            } finally {
                lock.unlock();
            }
            future.whenComplete((r, t) -> {
                lock.lock();
                try {
                    inProgressBatchCount--;
                } finally {
                    lock.unlock();
                }
            });
        }, LOG);
    }

    @Override
    public Optional<QueueOperationInfo> reclaimRequest(Request request, boolean forefront) {
        return managerHolding(request).reclaimRequest(request, forefront);
    }

    @Override
    public Optional<QueueOperationInfo> markRequestAsHandled(Request request) {
        RequestManager manager = managerHolding(request);
        recordProgress(request.url());
        return manager.markRequestAsHandled(request);
    }

    private static String inFlightKey(Request request) {
        return request.id().orElse(request.uniqueKey());
    }

    /** The manager a request in the consumer's hands came from: the wrapped one if fetched from there, else by domain. */
    private RequestManager managerHolding(Request request) {
        boolean fromInner;
        lock.lock();
        try {
            fromInner = inFlightFromInner.remove(inFlightKey(request));
        } finally {
            lock.unlock();
        }
        if (fromInner) {
            return resolvedInner;
        }
        return selectManagerOrThrow(request.url());
    }

    @Override
    public long getTotalCount() {
        long sum = getInner().getTotalCount();
        for (RequestManager m : getSubManagers()) {
            sum += m.getTotalCount();
        }
        return sum - migrated();
    }

    @Override
    public long getPendingCount() {
        long sum = getInner().getPendingCount();
        for (RequestManager m : getSubManagers()) {
            sum += m.getPendingCount();
        }
        return sum;
    }

    @Override
    public long getHandledCount() {
        long sum = getInner().getHandledCount();
        for (RequestManager m : getSubManagers()) {
            sum += m.getHandledCount();
        }
        return sum - migrated();
    }

    private int migrated() {
        lock.lock();
        try {
            return migratedFromInner;
        } finally {
            lock.unlock();
        }
    }

    private record Cooling(RequestManager subManager, long readyAt) {
    }

    @Override
    public Readiness checkReadiness() {
        ensureSubManagers();
        long now = System.currentTimeMillis();
        List<RequestManager> dispatchable = new ArrayList<>();
        List<Cooling> cooling = new ArrayList<>();
        List<DomainState> stallCandidates = new ArrayList<>();
        lock.lock();
        try {
            for (DomainState state : domainStates.values()) {
                Optional<RequestManager> sub = subManager(state.domain);
                if (sub.isEmpty()) {
                    continue;
                }
                if (state.isStalling(now, maxDomainStallMillis)) {
                    stallCandidates.add(state);
                    continue;
                }
                long readyAt = state.throttledUntil();
                if (now >= readyAt) {
                    dispatchable.add(sub.get());
                } else {
                    cooling.add(new Cooling(sub.get(), readyAt));
                }
            }
        } finally {
            lock.unlock();
        }
        Readiness probed = getInner().checkReadiness();
        for (RequestManager m : dispatchable) {
            probed = Readiness.join(probed, m.checkReadiness());
        }
        if (probed instanceof Readiness.Ready) {
            return probed;
        }
        cooling.sort((a, b) -> Long.compare(a.readyAt(), b.readyAt()));
        for (Cooling c : cooling) {
            if (!(c.subManager().checkReadiness() instanceof Readiness.Finished)) {
                return Readiness.join(probed, Readiness.waiting(Instant.ofEpochMilli(c.readyAt())));
            }
        }
        int batches;
        lock.lock();
        try {
            batches = inProgressBatchCount;
        } finally {
            lock.unlock();
        }
        if (batches > 0 && probed instanceof Readiness.Finished) {
            return Readiness.waiting();
        }
        if (!stallCandidates.isEmpty()) {
            List<DomainState> stalled = new ArrayList<>();
            for (DomainState state : stallCandidates) {
                Optional<RequestManager> sub = subManager(state.domain);
                if (sub.isPresent() && sub.get().checkReadiness() instanceof Readiness.Ready) {
                    stalled.add(state);
                }
            }
            if (!stalled.isEmpty()) {
                StringBuilder summary = new StringBuilder();
                for (DomainState s : stalled) {
                    if (summary.length() > 0) {
                        summary.append(", ");
                    }
                    summary.append('"').append(s.domain).append("\" (").append((now - s.rateLimitedSince) / 1000).append("s)");
                }
                return Readiness.join(probed, Readiness.stalled(summary + " rate-limited every request for longer than maxDomainStall ("
                        + maxDomainStallMillis / 1000 + "s). Waiting longer will not help - lower the crawler's concurrency, or drop these "
                        + "domains. Their requests are still queued, so re-running with `purgeOnStart` disabled will resume them if the rate limit lifts."));
            }
        }
        return probed;
    }

    @Override
    public void purge() {
        purgeDomainQueues();
        getInner().purge();
    }

    private void purgeDomainQueues() {
        for (RequestManager m : getSubManagers()) {
            m.purge();
        }
        lock.lock();
        try {
            migratedFromInner = 0;
            for (DomainState s : domainStates.values()) {
                s.consecutive429Count = 0;
                s.backoffUntil = 0;
                s.crawlDelayUntil = 0;
                s.backoffDecaysAt = 0;
                s.rateLimitedSince = 0;
                s.lastRateLimitedAt = 0;
            }
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void setExpectedRequestProcessingTime(Duration duration) {
        lock.lock();
        try {
            expectedRequestProcessingTime = duration;
        } finally {
            lock.unlock();
        }
        for (RequestManager m : getSubManagers()) {
            m.setExpectedRequestProcessingTime(duration);
        }
        RequestManager inner = resolvedInner;
        if (inner != null) {
            inner.setExpectedRequestProcessingTime(duration);
        }
    }

    @Override
    public boolean extendRequestProcessingTime(Request request, Duration extension) {
        boolean fromInner;
        lock.lock();
        try {
            fromInner = inFlightFromInner.contains(inFlightKey(request));
        } finally {
            lock.unlock();
        }
        RequestManager manager = fromInner ? resolvedInner : selectManagerOrThrow(request.url());
        return manager.extendRequestProcessingTime(request, extension);
    }

    /** Throttled domains that may be dispatched to now, longest-overdue first (only those with an opened sub-queue). */
    private List<String> fetchableDomains() {
        long now = System.currentTimeMillis();
        lock.lock();
        try {
            return domainStates.values().stream()
                    .filter(s -> now >= s.throttledUntil() && !s.isStalling(now, maxDomainStallMillis) && subManager(s.domain).isPresent())
                    .sorted((a, b) -> Long.compare(a.throttledUntil(), b.throttledUntil()))
                    .map(s -> s.domain)
                    .toList();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public Optional<Request> fetchNextRequest() {
        ensureSubManagers();
        for (String domain : fetchableDomains()) {
            long before;
            lock.lock();
            try {
                DomainState state = domainStates.get(domain);
                before = state.crawlDelayUntil;
                long delay = state.crawlDelayMillis(minCrawlDelayMillis);
                if (delay > 0) {
                    // Armed before the fetch, so a concurrent fetch cannot dispatch into the same window.
                    state.crawlDelayUntil = System.currentTimeMillis() + delay;
                }
            } finally {
                lock.unlock();
            }
            Optional<Request> request = subManager(domain).map(m -> m.fetchNextRequest()).orElse(Optional.empty());
            if (request.isPresent()) {
                return request;
            }
            lock.lock();
            try {
                // No dispatch to pace, so the domain keeps its slot.
                domainStates.get(domain).crawlDelayUntil = before;
            } finally {
                lock.unlock();
            }
        }
        Optional<Request> request = fetchFromInner();
        if (request.isPresent()) {
            lock.lock();
            try {
                inFlightFromInner.add(inFlightKey(request.get()));
            } finally {
                lock.unlock();
            }
            if (throttlesEveryDomain) {
                warnOnce("innerNotThrottled", "Requests read directly from the wrapped request manager (for instance from a `RequestList` or a "
                        + "`requestsFromUrl` list) are not throttled, because they are not stored per domain. Enqueue them through the "
                        + "crawler - `crawler.run(requests)` or `crawler.addRequests()` - to have their domains paced.");
            }
        }
        return request;
    }

    /** Next request of the wrapped manager whose domain is not held back; held-back ones migrate into their sub-queue. */
    private Optional<Request> fetchFromInner() {
        RequestManager inner = getInner();
        for (int migrated = 0; migrated < MAX_INNER_MIGRATIONS; migrated++) {
            Optional<Request> request = inner.fetchNextRequest();
            if (request.isEmpty()) {
                return Optional.empty();
            }
            boolean heldBack;
            lock.lock();
            try {
                DomainState state = domainStates.get(extractDomain(request.get().url()));
                long now = System.currentTimeMillis();
                heldBack = state != null && !(now >= state.throttledUntil() && !state.isStalling(now, maxDomainStallMillis));
            } finally {
                lock.unlock();
            }
            if (!heldBack) {
                return request;
            }
            migrateToSubQueue(request.get(), inner);
        }
        return Optional.empty();
    }

    /** Moves a request into its domain's sub-queue: added there first, then marked handled in the wrapped manager. */
    private void migrateToSubQueue(Request request, RequestManager inner) {
        try {
            RequestManager sub = selectManagerOrThrow(request.url());
            Request copy = Request.fromStored(request.toStored());
            copy.setId(null);
            sub.addRequest(RequestSource.of(copy), false);
        } catch (RuntimeException e) {
            inner.reclaimRequest(request, true);
            throw e;
        }
        inner.markRequestAsHandled(request);
        lock.lock();
        try {
            migratedFromInner++;
        } finally {
            lock.unlock();
        }
    }

    /** Persists the discovered domain list one last time and stops its periodic persistence. */
    public void teardown() {
        if (throttlesEveryDomain) {
            discoveredDomains.teardown();
        }
    }

    /** Drops every managed storage. */
    public void drop() {
        RequestManager inner = getInner();
        for (RequestManager m : getSubManagers()) {
            if (m instanceof RequestQueue q) {
                q.drop();
            }
        }
        if (inner instanceof RequestQueue q) {
            q.drop();
        }
        synchronized (subManagerLock) {
            subManagers.clear();
            subManagersReady = false;
        }
    }

    /** Diagnostics: the domain keys currently throttled (listed and discovered). */
    public Set<String> throttledDomains() {
        ensureSubManagers();
        synchronized (subManagerLock) {
            return new LinkedHashSet<>(subManagers.keySet());
        }
    }

    /** Diagnostics: a domain's clocks. */
    public Optional<Instant> throttledUntil(String url) {
        lock.lock();
        try {
            DomainState state = domainStates.get(extractDomain(url));
            return state == null ? Optional.empty() : Optional.of(Instant.ofEpochMilli(state.throttledUntil()));
        } finally {
            lock.unlock();
        }
    }
}
