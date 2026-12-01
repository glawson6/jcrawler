package net.taptech.jcrawler.basic.statistics;

import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.core.Json;
import net.taptech.jcrawler.storage.KeyValueStore;
import net.taptech.jcrawler.storage.RecoverableState;
import net.taptech.jcrawler.storage.StorageIdentifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Collects per-request outcomes and errors for a run, logs them periodically and persists them under
 * {@code CRAWLEE_CRAWLER_STATISTICS_<id>} so they survive migrations. Thread-safe.
 *
 * <p>Ported from packages/basic-crawler/src/internals/crawlers/statistics.ts.
 */
public class Statistics implements CrawlerStatistics {

    private static final Logger LOG = LoggerFactory.getLogger(Statistics.class);
    private static final AtomicInteger NEXT_ID = new AtomicInteger();
    private static final Set<String> BUILT_IN_KEYS = Set.of("requestsSucceeded", "requestsFailed", "requestsRetries",
            "requestsFailedPerMinute", "requestsSucceededPerMinute", "requestMinDurationMillis", "requestMaxDurationMillis",
            "requestTotalFailedDurationMillis", "requestTotalSucceededDurationMillis", "crawlerStartedAt", "crawlerFinishedAt",
            "statsPersistedAt", "crawlerRuntimeMillis", "crawlerLastStartTimestamp", "requestRetryHistogram", "statsId",
            "requestAvgFailedDurationMillis", "requestAvgSucceededDurationMillis", "requestTotalDurationMillis", "requestsTotal",
            "requestsWithStatusCode", "errors", "retryErrors", "instanceStart");

    public record Options(
            Duration logInterval,
            String logMessage,
            Optional<StorageIdentifier> keyValueStore,
            PersistenceOptions persistenceOptions,
            boolean saveErrorSnapshots,
            Optional<String> id,
            Supplier<Map<String, Object>> stateExtension) {

        public Options {
            logInterval = logInterval == null ? Duration.ofSeconds(60) : logInterval;
            logMessage = logMessage == null ? "Statistics" : logMessage;
            keyValueStore = keyValueStore == null ? Optional.empty() : keyValueStore;
            persistenceOptions = persistenceOptions == null ? PersistenceOptions.enabled() : persistenceOptions;
            id = id == null ? Optional.empty() : id;
            stateExtension = stateExtension == null ? LinkedHashMap::new : stateExtension;
        }

        public static Options defaults() {
            return builder().build();
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private Duration logInterval = Duration.ofSeconds(60);
            private String logMessage = "Statistics";
            private StorageIdentifier keyValueStore;
            private PersistenceOptions persistenceOptions = PersistenceOptions.enabled();
            private boolean saveErrorSnapshots;
            private String id;
            private Supplier<Map<String, Object>> stateExtension = LinkedHashMap::new;

            public Builder logInterval(Duration v) { logInterval = v; return this; }
            public Builder logMessage(String v) { logMessage = v; return this; }
            public Builder keyValueStore(StorageIdentifier v) { keyValueStore = v; return this; }
            public Builder persistenceOptions(PersistenceOptions v) { persistenceOptions = v; return this; }
            public Builder persistenceEnabled(boolean v) { persistenceOptions = new PersistenceOptions(v); return this; }
            public Builder saveErrorSnapshots(boolean v) { saveErrorSnapshots = v; return this; }
            public Builder id(String v) { id = v; return this; }
            public Builder stateExtension(Supplier<Map<String, Object>> v) { stateExtension = v; return this; }

            public Options build() {
                return new Options(logInterval, logMessage, Optional.ofNullable(keyValueStore), persistenceOptions, saveErrorSnapshots,
                        Optional.ofNullable(id), stateExtension);
            }
        }
    }

    private final Options options;
    private final CrawlerScope scope;
    private final String id;
    private final String persistStateKey;
    private final ErrorTracker errorTracker = new ErrorTracker();
    private final ErrorTracker errorTrackerRetry = new ErrorTracker();
    private final Optional<ErrorSnapshotter> errorSnapshotter;
    private final RecoverableState<StatisticState> recoverableState;
    private final Map<String, Long> requestsInProgress = new HashMap<>();
    private ScheduledFuture<?> logTimer;

    public Statistics(CrawlerScope scope) {
        this(Options.defaults(), scope);
    }

    public Statistics(Options options, CrawlerScope scope) {
        this.options = options;
        this.scope = scope;
        this.id = options.id().orElseGet(() -> String.valueOf(NEXT_ID.getAndIncrement()));
        this.persistStateKey = "CRAWLEE_CRAWLER_STATISTICS_" + id;
        this.errorSnapshotter = options.saveErrorSnapshots() ? Optional.of(new ErrorSnapshotter()) : Optional.empty();
        for (String key : options.stateExtension().get().keySet()) {
            if (BUILT_IN_KEYS.contains(key)) {
                throw new IllegalArgumentException("The custom statistics field `" + key + "` collides with a built-in one - "
                        + "it would shadow the value the crawler tracks. Rename it in `stateExtension`.");
            }
        }
        RecoverableState.Builder<StatisticState> b = RecoverableState.<StatisticState>builder()
                .scope(scope)
                .persistStateKey(persistStateKey)
                .persistenceEnabled(options.persistenceOptions().enable())
                .defaultState(this::defaultState)
                .serialize(s -> toPersistedMap((StatisticState) s))
                .deserialize(this::deserialize);
        options.keyValueStore().ifPresent(b::keyValueStore);
        this.recoverableState = b.build();
        reset();
    }

    @Override
    public String id() {
        return id;
    }

    public String persistStateKey() {
        return persistStateKey;
    }

    @Override
    public ErrorTracker errorTracker() {
        return errorTracker;
    }

    @Override
    public ErrorTracker errorTrackerRetry() {
        return errorTrackerRetry;
    }

    public Optional<ErrorSnapshotter> errorSnapshotter() {
        return errorSnapshotter;
    }

    @Override
    public StatisticState state() {
        return recoverableState.currentValue();
    }

    @Override
    public List<Integer> requestRetryHistogram() {
        return state().requestRetryHistogram;
    }

    private StatisticState defaultState() {
        StatisticState s = new StatisticState();
        s.extension.putAll(options.stateExtension().get());
        return s;
    }

    /** Pristine values; the persisted record is left alone (see {@link #resetStore()}). */
    public synchronized void reset() {
        errorTracker.reset();
        errorTrackerRetry.reset();
        recoverableState.reset();
        requestsInProgress.clear();
    }

    /** Clears the persisted record; throws while capturing. */
    public synchronized void resetStore() {
        recoverableState.resetStore();
    }

    @Override
    public synchronized void registerStatusCode(int code) {
        state().requestsWithStatusCode.merge(String.valueOf(code), 1L, Long::sum);
    }

    @Override
    public synchronized void recordRequestStart(String requestId) {
        requestsInProgress.put(requestId, System.currentTimeMillis());
    }

    @Override
    public synchronized void recordRequestSuccess(String requestId, int retryCount) {
        Long started = requestsInProgress.remove(requestId);
        if (started == null) {
            return;
        }
        long duration = System.currentTimeMillis() - started;
        StatisticState s = state();
        s.requestsSucceeded++;
        s.requestTotalSucceededDurationMillis += duration;
        saveRetryCountForRequest(retryCount);
        if (duration < s.requestMinDurationMillis) {
            s.requestMinDurationMillis = duration;
        }
        if (duration > s.requestMaxDurationMillis) {
            s.requestMaxDurationMillis = duration;
        }
    }

    @Override
    public synchronized void recordRequestFailure(String requestId, int retryCount) {
        Long started = requestsInProgress.remove(requestId);
        if (started == null) {
            return;
        }
        StatisticState s = state();
        s.requestTotalFailedDurationMillis += System.currentTimeMillis() - started;
        s.requestsFailed++;
        saveRetryCountForRequest(retryCount);
    }

    @Override
    public synchronized void discardRequestRecord(String requestId) {
        requestsInProgress.remove(requestId);
    }

    @Override
    public synchronized CalculatedStatistics calculate() {
        StatisticState s = state();
        long totalMillis = System.currentTimeMillis() - s.instanceStart;
        double totalMinutes = totalMillis / 1000.0 / 60.0;
        Optional<Long> avgFailed = s.requestsFailed == 0 ? Optional.empty() : Optional.of(Math.round((double) s.requestTotalFailedDurationMillis / s.requestsFailed));
        Optional<Long> avgSucceeded = s.requestsSucceeded == 0 ? Optional.empty() : Optional.of(Math.round((double) s.requestTotalSucceededDurationMillis / s.requestsSucceeded));
        long perMinuteSucceeded = totalMinutes == 0 ? 0 : Math.round(s.requestsSucceeded / totalMinutes);
        long perMinuteFailed = totalMinutes == 0 ? 0 : (long) Math.floor(s.requestsFailed / totalMinutes);
        return new CalculatedStatistics(avgFailed, avgSucceeded, perMinuteSucceeded, perMinuteFailed,
                s.requestTotalSucceededDurationMillis + s.requestTotalFailedDurationMillis, s.requestsFailed + s.requestsSucceeded, totalMillis);
    }

    @Override
    public synchronized void startCapturing() {
        if (logTimer != null) {
            throw new IllegalStateException("Statistics.startCapturing() was already called - this instance is already capturing.");
        }
        recoverableState.initialize();
        StatisticState s = state();
        if (s.crawlerStartedAt == null) {
            s.crawlerStartedAt = Instant.now();
        }
        long millis = Math.max(1, options.logInterval().toMillis());
        logTimer = scope.scheduler().scheduleAtFixedRate(() -> {
            try {
                CalculatedStatistics c = calculate();
                LOG.info("{} {} retryHistogram={}", options.logMessage(), Json.stringify(c), requestRetryHistogram());
            } catch (RuntimeException e) {
                LOG.debug("statistics logging failed", e);
            }
        }, millis, millis, TimeUnit.MILLISECONDS);
    }

    @Override
    public synchronized void stopCapturing() {
        stopLogging();
        state().crawlerFinishedAt = Instant.now();
        recoverableState.teardown();
    }

    private void stopLogging() {
        if (logTimer != null) {
            logTimer.cancel(false);
            logTimer = null;
        }
    }

    @Override
    public synchronized void registerRetry(int retryCount) {
        if (retryCount < 0) {
            return;
        }
        StatisticState s = state();
        if (retryCount == 1) {
            s.requestsRetries++;
        }
        List<Integer> h = s.requestRetryHistogram;
        while (h.size() <= retryCount) {
            h.add(0);
        }
        h.set(retryCount, h.get(retryCount) + 1);
        int previous = retryCount - 1;
        if (previous > 0) {
            while (h.size() <= previous) {
                h.add(0);
            }
            if (h.get(previous) > 0) {
                h.set(previous, h.get(previous) - 1);
            }
        }
    }

    private void saveRetryCountForRequest(int retryCount) {
        if (retryCount < 0) {
            return;
        }
        StatisticState s = state();
        List<Integer> h = s.requestRetryHistogram;
        while (h.size() <= retryCount) {
            h.add(0);
        }
        if (retryCount == 0) {
            h.set(0, h.get(0) + 1);
        } else if (h.get(retryCount) == 0) {
            h.set(retryCount, h.get(retryCount) + 1);
            s.requestsRetries += retryCount;
        }
    }

    /** Persists now; failures are logged, not thrown (statistics are bookkeeping). */
    @Override
    public synchronized void persistState() {
        try {
            recoverableState.persistState();
        } catch (RuntimeException e) {
            LOG.warn("Failed to persist the statistics to {}: {}", persistStateKey, e.toString());
        }
    }

    /** The record as written to the key-value store (Crawlee's {@code toJSON()}). */
    public synchronized StatisticPersistedState toPersisted() {
        return toPersistedRecord(state());
    }

    private StatisticPersistedState toPersistedRecord(StatisticState s) {
        CalculatedStatistics c = calculate();
        List<Integer> histogram = new ArrayList<>(s.requestRetryHistogram);
        return new StatisticPersistedState(s.requestsSucceeded, s.requestsFailed, s.requestsRetries,
                c.requestsFailedPerMinute(), c.requestsSucceededPerMinute(),
                s.requestMinDurationMillis().orElse(null), s.requestMaxDurationMillis,
                s.requestTotalFailedDurationMillis, s.requestTotalSucceededDurationMillis,
                s.crawlerStartedAt == null ? null : Json.ISO_MILLIS.format(s.crawlerStartedAt),
                s.crawlerFinishedAt == null ? null : Json.ISO_MILLIS.format(s.crawlerFinishedAt),
                Json.ISO_MILLIS.format(Instant.now()), c.crawlerRuntimeMillis(), s.instanceStart, histogram, id,
                c.requestAvgFailedDurationMillis().orElse(null), c.requestAvgSucceededDurationMillis().orElse(null),
                c.requestTotalDurationMillis(), c.requestsTotal(), new LinkedHashMap<>(s.requestsWithStatusCode),
                errorTracker.toJsonTree(), errorTrackerRetry.toJsonTree());
    }

    private Map<String, Object> toPersistedMap(StatisticState s) {
        Map<String, Object> record = Json.parseMap(Json.stringify(toPersistedRecord(s)));
        Map<String, Object> out = new LinkedHashMap<>(record);
        s.extension.forEach(out::putIfAbsent);
        return out;
    }

    private StatisticState deserialize(Object persisted) {
        StatisticState fresh = defaultState();
        if (!(persisted instanceof Map<?, ?> raw)) {
            LOG.warn("Received invalid state from Key-value store, starting the statistics from scratch. persistStateKey={}", persistStateKey);
            return fresh;
        }
        StatisticPersistedState record;
        try {
            record = Json.mapper().convertValue(raw, StatisticPersistedState.class);
            if (record.requestRetryHistogram() == null || record.statsPersistedAt() == null) {
                throw new IllegalArgumentException("incomplete record");
            }
        } catch (RuntimeException e) {
            LOG.warn("Received invalid state from Key-value store, starting the statistics from scratch. persistStateKey={} issue={}", persistStateKey, e.getMessage());
            return fresh;
        }
        fresh.requestsSucceeded = record.requestsSucceeded();
        fresh.requestsFailed = record.requestsFailed();
        fresh.requestsRetries = record.requestsRetries();
        fresh.requestTotalFailedDurationMillis = record.requestTotalFailedDurationMillis();
        fresh.requestTotalSucceededDurationMillis = record.requestTotalSucceededDurationMillis();
        fresh.requestMinDurationMillis = record.requestMinDurationMillis() == null ? StatisticState.NO_DURATION : record.requestMinDurationMillis();
        fresh.requestMaxDurationMillis = record.requestMaxDurationMillis();
        fresh.crawlerRuntimeMillis = record.crawlerRuntimeMillis();
        fresh.requestRetryHistogram.clear();
        for (Integer n : record.requestRetryHistogram()) {
            fresh.requestRetryHistogram.add(n == null ? 0 : n);
        }
        fresh.crawlerStartedAt = parse(record.crawlerStartedAt());
        fresh.crawlerFinishedAt = parse(record.crawlerFinishedAt());
        Instant persistedAt = parse(record.statsPersistedAt());
        fresh.statsPersistedAt = persistedAt;
        if (persistedAt != null) {
            fresh.instanceStart = System.currentTimeMillis() - (persistedAt.toEpochMilli() - record.crawlerLastStartTimestamp());
        }
        if (record.requestsWithStatusCode() != null) {
            fresh.requestsWithStatusCode.putAll(record.requestsWithStatusCode());
        }
        for (Map.Entry<?, ?> e : raw.entrySet()) {
            String key = String.valueOf(e.getKey());
            if (fresh.extension.containsKey(key) && e.getValue() != null) {
                fresh.extension.put(key, e.getValue());
            }
        }
        LOG.debug("Recreating state from KeyValueStore persistStateKey={}", persistStateKey);
        return fresh;
    }

    private static Instant parse(String iso) {
        if (iso == null || iso.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(iso);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The key-value store the state is persisted in (default store unless configured). */
    public KeyValueStore keyValueStore() {
        return options.keyValueStore().map(idf -> KeyValueStore.open(scope, idf)).orElseGet(() -> KeyValueStore.open(scope, StorageIdentifier.defaultStorage()));
    }
}
