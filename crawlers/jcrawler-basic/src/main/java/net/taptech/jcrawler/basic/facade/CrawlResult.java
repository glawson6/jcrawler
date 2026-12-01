package net.taptech.jcrawler.basic.facade;

import net.taptech.jcrawler.basic.statistics.FinalStatistics;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The outcome of a crawl: the dataset items, the final statistics, how many links were skipped per reason, the
 * failures (one line per request) and the storage ids the data lives in.
 */
public record CrawlResult(
        List<Map<String, Object>> items,
        FinalStatistics statistics,
        Map<String, Long> skipped,
        List<String> errors,
        Optional<String> datasetId,
        Optional<String> requestQueueId) {

    public CrawlResult {
        items = items == null ? List.of() : List.copyOf(items);
        skipped = skipped == null ? Map.of() : Map.copyOf(skipped);
        errors = errors == null ? List.of() : List.copyOf(errors);
        datasetId = datasetId == null ? Optional.empty() : datasetId;
        requestQueueId = requestQueueId == null ? Optional.empty() : requestQueueId;
    }
}
