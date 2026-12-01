package net.taptech.jcrawler.request;

/** Result of a single queue operation. Ported from packages/core/src/storages/request-provider.ts. */
public record QueueOperationInfo(String requestId, String uniqueKey, boolean wasAlreadyPresent, boolean wasAlreadyHandled, boolean forefront) {
}
