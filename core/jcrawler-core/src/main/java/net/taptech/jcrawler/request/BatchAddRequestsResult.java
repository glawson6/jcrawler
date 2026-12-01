package net.taptech.jcrawler.request;

import java.util.List;

/** Backend-level result of adding a batch of requests. */
public record BatchAddRequestsResult(List<ProcessedRequest> processedRequests, List<UnprocessedRequest> unprocessedRequests) {
}
