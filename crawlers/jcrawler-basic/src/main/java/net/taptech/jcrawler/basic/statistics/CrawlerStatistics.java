package net.taptech.jcrawler.basic.statistics;

import java.util.List;

/**
 * The statistics surface a crawler depends on; {@link Statistics} is the default implementation and a custom one
 * can be injected through the crawler's {@code statistics} option (the crawler never resets an injected instance).
 *
 * <p>Ported from packages/basic-crawler/src/internals/crawlers/statistics.ts ({@code IStatistics}).
 */
public interface CrawlerStatistics {

    String id();

    ErrorTracker errorTracker();

    ErrorTracker errorTrackerRetry();

    StatisticState state();

    List<Integer> requestRetryHistogram();

    void recordRequestStart(String id);

    void recordRequestSuccess(String id, int retryCount);

    void recordRequestFailure(String id, int retryCount);

    void discardRequestRecord(String id);

    void registerStatusCode(int code);

    CalculatedStatistics calculate();

    void startCapturing();

    void stopCapturing();

    default void registerRetry(int retryCount) {
    }

    default void persistState() {
    }

    /** Summary returned from {@code crawler.run()}. */
    default FinalStatistics finalStatistics() {
        CalculatedStatistics c = calculate();
        StatisticState s = state();
        return new FinalStatistics(s.requestsSucceeded, s.requestsFailed, List.copyOf(requestRetryHistogram()),
                c.requestAvgFailedDurationMillis(), c.requestAvgSucceededDurationMillis(), c.requestsSucceededPerMinute(),
                c.requestsFailedPerMinute(), c.requestTotalDurationMillis(), c.requestsTotal(), c.crawlerRuntimeMillis());
    }
}
