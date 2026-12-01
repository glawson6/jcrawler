package net.taptech.jcrawler.request;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Result of {@link RequestManager#addRequestsBatched}: the synchronously added first chunk, a future for
 * the background remainder, and (when a limit was given and awaited) the sources that exceeded it.
 */
public record AddRequestsBatchedResult(
        List<ProcessedRequest> addedRequests,
        CompletableFuture<List<ProcessedRequest>> waitForAllRequestsToBeAdded,
        Optional<List<RequestSource>> requestsOverLimit) {
}
