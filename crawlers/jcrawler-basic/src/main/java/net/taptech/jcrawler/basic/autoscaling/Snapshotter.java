package net.taptech.jcrawler.basic.autoscaling;

import java.util.ArrayList;
import java.util.List;

/**
 * Owns the built-in load signals that were not switched off.
 *
 * <p>Ported from packages/basic-crawler/src/internals/autoscaling/snapshotter.ts.
 */
public final class Snapshotter {

    private final List<LoadSignal> signals = new ArrayList<>();

    public Snapshotter(LoadSignalsOptions options) {
        options.memory().ifPresent(o -> signals.add(new MemoryLoadSignal(o)));
        options.schedulerLag().ifPresent(o -> signals.add(new SchedulerLagLoadSignal(o)));
        options.cpu().ifPresent(o -> signals.add(new CpuLoadSignal(o)));
        options.storageBackend().ifPresent(o -> signals.add(new StorageBackendLoadSignal(o)));
    }

    public List<LoadSignal> getLoadSignals() {
        return List.copyOf(signals);
    }

    public void start(LoadSignalStartContext context) {
        for (LoadSignal s : signals) {
            s.start(context);
        }
    }

    public void stop() {
        for (LoadSignal s : signals) {
            s.stop();
        }
    }
}
