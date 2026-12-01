package net.taptech.jcrawler.basic.autoscaling;

import net.taptech.jcrawler.config.Configuration;
import net.taptech.jcrawler.events.EventType;
import net.taptech.jcrawler.events.Subscription;
import net.taptech.jcrawler.events.SystemInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Tracks memory via {@code SYSTEM_INFO} events; overloaded when used/limit exceeds {@code maxUsedRatio}. Warns
 * (rate-limited to 10 s) on critical overload.
 *
 * <p>Ported from packages/basic-crawler/src/internals/autoscaling/memory-load-signal.ts.
 */
public final class MemoryLoadSignal implements LoadSignal {

    private static final Logger LOG = LoggerFactory.getLogger(MemoryLoadSignal.class);
    private static final double RESERVE_MEMORY_RATIO = 0.5;
    private static final long CRITICAL_OVERLOAD_RATE_LIMIT_MILLIS = 10_000;

    public record Options(double maxUsedRatio, double overloadedRatio) {
        public static Options defaults() {
            return new Options(0.9, 0.2);
        }
    }

    public record MemorySnapshot(Instant createdAt, boolean isOverloaded, Optional<Long> usedBytes) implements LoadSnapshot {
    }

    private final Options options;
    private final SnapshotStore<MemorySnapshot> store = new SnapshotStore<>();
    private volatile long maxMemoryBytes;
    private volatile Optional<Double> maxMemoryRatio = Optional.empty();
    private volatile Subscription subscription;
    private volatile Instant lastCriticalWarningAt;

    public MemoryLoadSignal() {
        this(Options.defaults());
    }

    public MemoryLoadSignal(Options options) {
        this.options = options;
    }

    @Override
    public String name() {
        return MEMORY;
    }

    @Override
    public double overloadedRatio() {
        return options.overloadedRatio();
    }

    @Override
    public void start(LoadSignalStartContext context) {
        store.useSampleWindow(context.maxSampleWindow());
        store.clear();
        Configuration config = context.scope().configuration();
        if (config.memoryMbytes().isPresent()) {
            maxMemoryBytes = config.memoryMbytes().get() * 1024 * 1024;
            maxMemoryRatio = Optional.empty();
        } else {
            maxMemoryRatio = Optional.of(config.availableMemoryRatio());
            LOG.debug("Setting max memory of this run to {} % of available memory. Use the CRAWLEE_MEMORY_MBYTES or "
                    + "CRAWLEE_AVAILABLE_MEMORY_RATIO environment variable to override it.", config.availableMemoryRatio() * 100);
            maxMemoryBytes = context.scope().systemInfoProbe().totalMemoryBytes().orElse(Runtime.getRuntime().maxMemory());
        }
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

    /** Records a snapshot from a SYSTEM_INFO payload (exposed for tests). */
    public void handle(SystemInfo info) {
        Instant createdAt = info.createdAt() == null ? Instant.now() : info.createdAt();
        long used = info.memCurrentBytes().orElse(0L);
        double limit = maxMemoryBytes;
        if (maxMemoryRatio.isPresent() && maxMemoryRatio.get() > 0) {
            limit = maxMemoryRatio.get() * info.memTotalBytes().orElse(maxMemoryBytes);
        }
        boolean overloaded = limit > 0 && used / limit > options.maxUsedRatio();
        store.push(new MemorySnapshot(createdAt, overloaded, info.memCurrentBytes()), createdAt);
        warnOnCriticalOverload(createdAt, used, limit);
    }

    private void warnOnCriticalOverload(Instant createdAt, long used, double effectiveMax) {
        Instant last = lastCriticalWarningAt;
        if (last != null && createdAt.toEpochMilli() < last.toEpochMilli() + CRITICAL_OVERLOAD_RATE_LIMIT_MILLIS) {
            return;
        }
        double maxDesired = options.maxUsedRatio() * effectiveMax;
        double reserve = effectiveMax * (1 - options.maxUsedRatio()) * RESERVE_MEMORY_RATIO;
        if (used > maxDesired + reserve) {
            long pct = Math.round(used / effectiveMax * 100);
            LOG.warn("Memory is critically overloaded. Using {} MB of {} MB ({}%). Consider increasing available memory.",
                    used / (1024 * 1024), Math.round(effectiveMax / (1024 * 1024)), pct);
            lastCriticalWarningAt = createdAt;
        }
    }
}
