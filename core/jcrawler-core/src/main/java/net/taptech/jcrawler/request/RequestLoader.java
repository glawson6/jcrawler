package net.taptech.jcrawler.request;

import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Optional;

/**
 * Read-only source of requests.
 *
 * <p>Ported from packages/core/src/storages/request-loader.ts ({@code IRequestLoader}).
 */
public interface RequestLoader {

    long getTotalCount();

    long getPendingCount();

    long getHandledCount();

    Readiness checkReadiness();

    Optional<Request> fetchNextRequest();

    Optional<QueueOperationInfo> markRequestAsHandled(Request request);

    /** Iterates by fetching until the loader is finished (requests are not marked as handled). */
    default Iterator<Request> iterator() {
        return new Iterator<>() {
            private Request next;

            @Override
            public boolean hasNext() {
                if (next != null) {
                    return true;
                }
                while (true) {
                    Optional<Request> r = fetchNextRequest();
                    if (r.isPresent()) {
                        next = r.get();
                        return true;
                    }
                    if (checkReadiness() instanceof Readiness.Finished) {
                        return false;
                    }
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                }
            }

            @Override
            public Request next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                Request r = next;
                next = null;
                return r;
            }
        };
    }
}
