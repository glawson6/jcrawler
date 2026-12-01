package net.taptech.jcrawler.request;

import java.time.Duration;
import java.util.Optional;

/**
 * Options for {@link RequestManager#addRequestsBatched}.
 *
 * <p>Ported from packages/core/src/storages/request-provider.ts ({@code AddRequestsBatchedOptions}).
 */
public record AddRequestsBatchedOptions(
        boolean forefront,
        boolean waitForAllRequestsToBeAdded,
        int batchSize,
        Duration waitBetweenBatches,
        Optional<Long> maxNewRequests) {

    public AddRequestsBatchedOptions {
        if (batchSize <= 0) {
            throw new IllegalArgumentException("batchSize must be positive");
        }
        if (waitBetweenBatches == null || waitBetweenBatches.isNegative()) {
            throw new IllegalArgumentException("waitBetweenBatches must be non-negative");
        }
    }

    public static AddRequestsBatchedOptions defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private boolean forefront;
        private boolean waitForAllRequestsToBeAdded;
        private int batchSize = 1000;
        private Duration waitBetweenBatches = Duration.ofSeconds(1);
        private Long maxNewRequests;

        public Builder forefront(boolean v) { forefront = v; return this; }
        public Builder waitForAllRequestsToBeAdded(boolean v) { waitForAllRequestsToBeAdded = v; return this; }
        public Builder batchSize(int v) { batchSize = v; return this; }
        public Builder waitBetweenBatches(Duration v) { waitBetweenBatches = v; return this; }
        public Builder maxNewRequests(Long v) { maxNewRequests = v; return this; }

        public AddRequestsBatchedOptions build() {
            return new AddRequestsBatchedOptions(forefront, waitForAllRequestsToBeAdded, batchSize, waitBetweenBatches, Optional.ofNullable(maxNewRequests));
        }
    }
}
