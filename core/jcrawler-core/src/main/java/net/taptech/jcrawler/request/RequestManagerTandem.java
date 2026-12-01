package net.taptech.jcrawler.request;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Combines a read-only {@link RequestLoader} with a writable {@link RequestManager}: requests are read
 * from the loader first and transferred (forefront) into the manager, which also receives new and
 * reclaimed requests.
 *
 * <p>Ported from packages/core/src/storages/request-manager-tandem.ts.
 */
public final class RequestManagerTandem implements RequestManager {

    private static final Logger LOG = LoggerFactory.getLogger(RequestManagerTandem.class);

    private final RequestLoader loader;
    private final Supplier<RequestManager> managerFactory;
    private volatile RequestManager manager;
    private volatile Duration expectedProcessingTime;

    public RequestManagerTandem(RequestLoader loader, RequestManager manager) {
        this.loader = Objects.requireNonNull(loader);
        this.manager = Objects.requireNonNull(manager);
        this.managerFactory = () -> manager;
    }

    /** Lazy variant: the manager is opened on first use. */
    public RequestManagerTandem(RequestLoader loader, Supplier<RequestManager> managerFactory) {
        this.loader = Objects.requireNonNull(loader);
        this.managerFactory = Objects.requireNonNull(managerFactory);
    }

    private RequestManager manager() {
        RequestManager m = manager;
        if (m == null) {
            synchronized (this) {
                if (manager == null) {
                    manager = managerFactory.get();
                    if (expectedProcessingTime != null) {
                        manager.setExpectedRequestProcessingTime(expectedProcessingTime);
                    }
                }
                m = manager;
            }
        }
        return m;
    }

    public RequestLoader loader() {
        return loader;
    }

    /** True unless a transfer was attempted and failed (the request is dropped, not reclaimed). */
    private boolean transferNextRequestToQueue() {
        Optional<Request> request = loader.fetchNextRequest();
        if (request.isEmpty()) {
            return true;
        }
        Request r = request.get();
        try {
            manager().addRequest(RequestSource.of(r), true);
            return true;
        } catch (RuntimeException e) {
            LOG.error("Adding request from the RequestLoader to the RequestManager failed, the request has been dropped. url={} uniqueKey={}: {}",
                    r.url(), r.uniqueKey(), e.toString());
            return false;
        } finally {
            loader.markRequestAsHandled(r);
        }
    }

    @Override
    public Optional<Request> fetchNextRequest() {
        if (loader.checkReadiness() instanceof Readiness.Ready) {
            if (!transferNextRequestToQueue()) {
                return Optional.empty();
            }
        }
        return manager().fetchNextRequest();
    }

    @Override
    public Readiness checkReadiness() {
        return Readiness.join(loader.checkReadiness(), manager().checkReadiness());
    }

    @Override
    public long getHandledCount() {
        return manager().getHandledCount();
    }

    @Override
    public long getTotalCount() {
        return manager().getTotalCount() + loader.getPendingCount();
    }

    @Override
    public long getPendingCount() {
        return manager().getPendingCount() + loader.getPendingCount();
    }

    @Override
    public Optional<QueueOperationInfo> markRequestAsHandled(Request request) {
        return manager().markRequestAsHandled(request);
    }

    @Override
    public Optional<QueueOperationInfo> reclaimRequest(Request request, boolean forefront) {
        return manager().reclaimRequest(request, forefront);
    }

    @Override
    public QueueOperationInfo addRequest(RequestSource source, boolean forefront) {
        return manager().addRequest(source, forefront);
    }

    @Override
    public AddRequestsBatchedResult addRequestsBatched(Iterable<? extends RequestSource> sources, AddRequestsBatchedOptions options) {
        return manager().addRequestsBatched(sources, options);
    }

    @Override
    public void purge() {
        manager().purge();
    }

    @Override
    public void setExpectedRequestProcessingTime(Duration duration) {
        expectedProcessingTime = duration;
        RequestManager m = manager;
        if (m != null) {
            m.setExpectedRequestProcessingTime(duration);
        }
    }

    @Override
    public boolean recordPacingSignal(PacingSignal signal) {
        RequestManager m = manager;
        return m != null && m.recordPacingSignal(signal);
    }

    @Override
    public boolean extendRequestProcessingTime(Request request, Duration extension) {
        return manager().extendRequestProcessingTime(request, extension);
    }
}
