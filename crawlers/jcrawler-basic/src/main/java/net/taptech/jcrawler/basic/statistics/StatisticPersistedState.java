package net.taptech.jcrawler.basic.statistics;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.util.List;
import java.util.Map;

/**
 * The persisted record ({@code CRAWLEE_CRAWLER_STATISTICS_<id>}), in Crawlee's field order. {@code null}s stand for
 * Crawlee's {@code Infinity}. Custom extension fields are merged in at the top level.
 *
 * <p>Ported from packages/basic-crawler/src/internals/crawlers/statistics.ts ({@code StatisticPersistedState}).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonPropertyOrder({"requestsSucceeded", "requestsFailed", "requestsRetries", "requestsFailedPerMinute", "requestsSucceededPerMinute",
        "requestMinDurationMillis", "requestMaxDurationMillis", "requestTotalFailedDurationMillis", "requestTotalSucceededDurationMillis",
        "crawlerStartedAt", "crawlerFinishedAt", "statsPersistedAt", "crawlerRuntimeMillis", "crawlerLastStartTimestamp",
        "requestRetryHistogram", "statsId", "requestAvgFailedDurationMillis", "requestAvgSucceededDurationMillis",
        "requestTotalDurationMillis", "requestsTotal", "requestsWithStatusCode", "errors", "retryErrors"})
public record StatisticPersistedState(
        long requestsSucceeded,
        long requestsFailed,
        long requestsRetries,
        Long requestsFailedPerMinute,
        Long requestsSucceededPerMinute,
        Long requestMinDurationMillis,
        long requestMaxDurationMillis,
        long requestTotalFailedDurationMillis,
        long requestTotalSucceededDurationMillis,
        String crawlerStartedAt,
        String crawlerFinishedAt,
        String statsPersistedAt,
        long crawlerRuntimeMillis,
        long crawlerLastStartTimestamp,
        List<Integer> requestRetryHistogram,
        String statsId,
        Long requestAvgFailedDurationMillis,
        Long requestAvgSucceededDurationMillis,
        long requestTotalDurationMillis,
        long requestsTotal,
        Map<String, Long> requestsWithStatusCode,
        Map<String, Object> errors,
        Map<String, Object> retryErrors) {
}
