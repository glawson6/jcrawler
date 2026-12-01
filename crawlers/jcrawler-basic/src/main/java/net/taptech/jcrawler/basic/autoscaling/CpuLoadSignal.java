package net.taptech.jcrawler.basic.autoscaling;

import net.taptech.jcrawler.events.EventType;
import net.taptech.jcrawler.events.Subscription;
import net.taptech.jcrawler.events.SystemInfo;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Tracks CPU via {@code SYSTEM_INFO} events.
 *
 * <p>Ported from packages/basic-crawler/src/internals/autoscaling/cpu-load-signal.ts.
 */
public final class CpuLoadSignal implements LoadSignal {

    public record Options(double overloadedRatio) {
        public static Options defaults() {
            return new Options(0.4);
        }
    }

    public record CpuSnapshot(Instant createdAt, boolean isOverloaded, Optional<Double> usedRatio) implements LoadSnapshot {
    }

    private final Options options;
    private final SnapshotStore<CpuSnapshot> store = new SnapshotStore<>();
    private volatile Subscription subscription;

    public CpuLoadSignal() {
        this(Options.defaults());
    }

    public CpuLoadSignal(Options options) {
        this.options = options;
    }

    @Override
    public String name() {
        return CPU;
    }

    @Override
    public double overloadedRatio() {
        return options.overloadedRatio();
    }

    @Override
    public void start(LoadSignalStartContext context) {
        store.useSampleWindow(context.maxSampleWindow());
        store.clear();
        subscription = context.scope().eventManager().on(EventType.SYSTEM_INFO, SystemInfo.class, this::handle);
    }

    @Override
    public void stop() {
        Subscription s = subscription;
        if (s != null) {
            s.close();
            subscription = null;
        }
    }

    @Override
    public List<LoadSnapshot> getSample(Optional<Duration> window) {
        return List.copyOf(store.getSample(window));
    }

    public void handle(SystemInfo info) {
        Instant createdAt = info.createdAt() == null ? Instant.now() : info.createdAt();
        store.push(new CpuSnapshot(createdAt, info.isCpuOverloaded().orElse(false), info.cpuCurrentUsage()), createdAt);
    }
}
