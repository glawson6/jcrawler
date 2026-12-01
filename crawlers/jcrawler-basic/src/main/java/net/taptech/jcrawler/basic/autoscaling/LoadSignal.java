package net.taptech.jcrawler.basic.autoscaling;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Reports whether a resource is overloaded. The {@link ConcurrencySystem} aggregates several; if any reports
 * overload, the system is overloaded. Implement to add custom signals.
 *
 * <p>Ported from packages/basic-crawler/src/internals/autoscaling/load-signal.ts.
 */
public interface LoadSignal {

    String MEMORY = "memInfo";
    String SCHEDULER_LAG = "schedulerLagInfo";
    String CPU = "cpuInfo";
    String STORAGE_BACKEND = "storageBackendInfo";

    /** Unique among the signals of one system; the four built-in names map to typed {@link SystemStatusInfo} fields. */
    String name();

    /** Fraction of overloaded time in a sample above which the signal counts as overloaded. */
    double overloadedRatio();

    /** Starts collecting; may be a restart, so previous snapshots are dropped. */
    void start(LoadSignalStartContext context);

    void stop();

    /** Snapshots within the window (newest-anchored); all snapshots when empty. */
    List<LoadSnapshot> getSample(Optional<Duration> window);
}
