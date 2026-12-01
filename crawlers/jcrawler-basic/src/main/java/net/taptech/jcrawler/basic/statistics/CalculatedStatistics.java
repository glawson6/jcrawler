package net.taptech.jcrawler.basic.statistics;

import java.util.Optional;

/**
 * Derived aggregates. Averages are empty until something succeeded or failed (Crawlee's {@code Infinity}).
 *
 * <p>Ported from packages/basic-crawler/src/internals/crawlers/statistics.ts ({@code CalculatedStatistics}).
 */
public record CalculatedStatistics(
        Optional<Long> requestAvgFailedDurationMillis,
        Optional<Long> requestAvgSucceededDurationMillis,
        long requestsSucceededPerMinute,
        long requestsFailedPerMinute,
        long requestTotalDurationMillis,
        long requestsTotal,
        long crawlerRuntimeMillis) {
}
