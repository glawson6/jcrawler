package net.taptech.jcrawler.basic.statistics;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Live statistics state. Mutable; guarded by the owning {@link Statistics}.
 *
 * <p>Ported from packages/basic-crawler/src/internals/crawlers/statistics.ts ({@code StatisticState}).
 */
public final class StatisticState {

    /** Stands for Crawlee's {@code Infinity}: no request has settled yet. */
    public static final long NO_DURATION = Long.MAX_VALUE;

    public long requestsSucceeded;
    public long requestsFailed;
    public long requestsRetries;
    public long requestsFailedPerMinute;
    public long requestsSucceededPerMinute;
    public long requestMinDurationMillis = NO_DURATION;
    public long requestMaxDurationMillis;
    public long requestTotalFailedDurationMillis;
    public long requestTotalSucceededDurationMillis;
    public Instant crawlerStartedAt;
    public Instant crawlerFinishedAt;
    public Instant statsPersistedAt;
    public long crawlerRuntimeMillis;
    public final Map<String, Long> requestsWithStatusCode = new LinkedHashMap<>();
    public final List<Integer> requestRetryHistogram = new ArrayList<>();
    /** Epoch millis when the current capture window started; rebased on load so runtime spans a migration. */
    public long instanceStart = System.currentTimeMillis();
    /** Custom fields ({@code stateExtension}); persisted and restored as-is. */
    public final Map<String, Object> extension = new LinkedHashMap<>();

    public Optional<Instant> crawlerStartedAt() { return Optional.ofNullable(crawlerStartedAt); }
    public Optional<Instant> crawlerFinishedAt() { return Optional.ofNullable(crawlerFinishedAt); }
    public Optional<Long> requestMinDurationMillis() { return requestMinDurationMillis == NO_DURATION ? Optional.empty() : Optional.of(requestMinDurationMillis); }
}
