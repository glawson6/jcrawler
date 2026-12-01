package net.taptech.jcrawler.basic.autoscaling;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * The Java stand-in for Crawlee's event-loop signal: measures how late a fixed-rate timer tick runs. On the JVM
 * that lateness comes from stop-the-world GC pauses and CPU starvation, the same "the process is choking" signal
 * the Node event-loop delay provided.
 *
 * <p>Ported from packages/basic-crawler/src/internals/autoscaling/event-loop-load-signal.ts.
 */
public final class SchedulerLagLoadSignal implements LoadSignal {

    public record Options(Duration snapshotInterval, Duration maxBlocked, double overloadedRatio) {
        public static Options defaults() {
            return new Options(Duration.ofMillis(500), Duration.ofMillis(50), 0.6);
        }

        /** Crawlee's HTTP-optimised tuning: 2 s interval, 100 ms blocked, 0.7 ratio. */
        public static Options httpOptimized() {
            return new Options(Duration.ofSeconds(2), Duration.ofMillis(100), 0.7);
        }
    }

    public record LagSnapshot(Instant createdAt, boolean isOverloaded, long exceededMillis) implements LoadSnapshot {
    }

    private final Options options;
    private final SnapshotStore<LagSnapshot> store = new SnapshotStore<>();
    private volatile ScheduledFuture<?> timer;

    public SchedulerLagLoadSignal() {
        this(Options.defaults());
    }

    public SchedulerLagLoadSignal(Options options) {
        this.options = options;
    }

    @Override
    public String name() {
        return SCHEDULER_LAG;
    }

    @Override
    public double overloadedRatio() {
        return options.overloadedRatio();
    }

    @Override
    public void start(LoadSignalStartContext context) {
        store.useSampleWindow(context.maxSampleWindow());
        store.clear();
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
    }

    @Override
    public List<LoadSnapshot> getSample(Optional<Duration> window) {
        return List.copyOf(store.getSample(window));
    }

    /** Records one snapshot: lateness beyond the interval is time the scheduler was blocked (exposed for tests). */
    public void handle() {
        Instant now = Instant.now();
        boolean overloaded = false;
        long exceeded = 0;
        Optional<LagSnapshot> previous = store.last();
        if (previous.isPresent()) {
            long delta = now.toEpochMilli() - previous.get().createdAt().toEpochMilli() - options.snapshotInterval().toMillis();
            long max = options.maxBlocked().toMillis();
            if (delta > max) {
                overloaded = true;
            }
            exceeded = Math.max(delta - max, 0);
        }
        store.push(new LagSnapshot(now, overloaded, exceeded), now);
    }
}
