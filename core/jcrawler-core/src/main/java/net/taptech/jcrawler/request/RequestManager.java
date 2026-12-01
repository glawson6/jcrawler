package net.taptech.jcrawler.request;

import java.time.Duration;
import java.util.Optional;

/**
 * Read-write request source.
 *
 * <p>Ported from packages/core/src/storages/request-manager.ts ({@code IRequestManager}).
 */
public interface RequestManager extends RequestLoader {

    Optional<QueueOperationInfo> reclaimRequest(Request request, boolean forefront);

    QueueOperationInfo addRequest(RequestSource source, boolean forefront);

    default QueueOperationInfo addRequest(RequestSource source) {
        return addRequest(source, false);
    }

    AddRequestsBatchedResult addRequestsBatched(Iterable<? extends RequestSource> sources, AddRequestsBatchedOptions options);

    default void purge() {
    }

    default void setExpectedRequestProcessingTime(Duration duration) {
    }

    /** Returns true when the signal was honoured. */
    boolean recordPacingSignal(PacingSignal signal);

    default boolean extendRequestProcessingTime(Request request, Duration extension) {
        return false;
    }
}
