package net.taptech.jcrawler.request;

/** One request accepted by a batch add. */
public record ProcessedRequest(String uniqueKey, String requestId, boolean wasAlreadyPresent, boolean wasAlreadyHandled) {
}
