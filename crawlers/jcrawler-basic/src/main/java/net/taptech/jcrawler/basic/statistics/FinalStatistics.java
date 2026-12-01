package net.taptech.jcrawler.basic.statistics;

import java.util.List;
import java.util.Optional;

/**
 * What {@code crawler.run()} returns.
 *
 * <p>Ported from packages/basic-crawler/src/internals/autoscaling/system-status.ts ({@code FinalStatistics}).
 */
public record FinalStatistics(
        long requestsSucceeded,
        long requestsFailed,
        List<Integer> retryHistogram,
        Optional<Long> requestAvgFailedDurationMillis,
        Optional<Long> requestAvgSucceededDurationMillis,
        long requestsSucceededPerMinute,
        long requestsFailedPerMinute,
        long requestTotalDurationMillis,
        long requestsTotal,
        long crawlerRuntimeMillis) {
}
