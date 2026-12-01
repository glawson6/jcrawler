package net.taptech.jcrawler.basic.autoscaling;

import net.taptech.jcrawler.storage.StorageBackend;
import net.taptech.jcrawler.storage.StorageBackendStats;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Polls the storage backend for rate-limit errors; overloaded when they grew by more than {@code maxErrors}
 * since the previous snapshot.
 *
 * <p>Ported from packages/basic-crawler/src/internals/autoscaling/storage-backend-load-signal.ts.
 */
public final class StorageBackendLoadSignal implements LoadSignal {

    private static final int RATE_LIMIT_ERROR_RETRY_COUNT = 2;

    public record Options(Duration snapshotInterval, int maxErrors, double overloadedRatio) {
        public static Options defaults() {
            return new Options(Duration.ofSeconds(1), 3, 0.3);
        }
    }

    public record BackendSnapshot(Instant createdAt, boolean isOverloaded, int rateLimitErrorCount) implements LoadSnapshot {
    }

    private final Options options;
    private final SnapshotStore<BackendSnapshot> store = new SnapshotStore<>();
    private volatile StorageBackend backend;
    private volatile ScheduledFuture<?> timer;

    public StorageBackendLoadSignal() {
        this(Options.defaults());
    }

    public StorageBackendLoadSignal(Options options) {
        this.options = options;
    }

    @Override
    public String name() {
        return STORAGE_BACKEND;
    }

    @Override
    public double overloadedRatio() {
        return options.overloadedRatio();
    }

    @Override
    public void start(LoadSignalStartContext context) {
        store.useSampleWindow(context.maxSampleWindow());
        store.clear();
        backend = context.scope().storageBackend();
        long millis = Math.max(1, options.snapshotInterval().toMillis());
        timer = context.scope().scheduler().scheduleAtFixedRate(this::handle, millis, millis, TimeUnit.MILLISECONDS);
    }

    @Override
    public void stop() {
        ScheduledFuture<?> t = timer;
        if (t != null) {
            t.cancel(false);
            timer = null;
        }
        backend = null;
    }

    @Override
    public List<LoadSnapshot> getSample(Optional<Duration> window) {
        return List.copyOf(store.getSample(window));
    }

    public void handle() {
        Instant now = Instant.now();
        StorageBackend b = backend;
        int current = 0;
        if (b != null) {
            Optional<StorageBackendStats> stats = b.stats();
            if (stats.isPresent()) {
                int[] errors = stats.get().rateLimitErrors();
                if (errors != null && errors.length > RATE_LIMIT_ERROR_RETRY_COUNT) {
                    current = errors[RATE_LIMIT_ERROR_RETRY_COUNT];
                }
            }
        }
        boolean overloaded = false;
        Optional<BackendSnapshot> previous = store.last();
        if (previous.isPresent() && current - previous.get().rateLimitErrorCount() > options.maxErrors()) {
            overloaded = true;
        }
        store.push(new BackendSnapshot(now, overloaded, current), now);
    }
}
