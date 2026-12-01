package net.taptech.jcrawler.basic.autoscaling;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Which load signals a {@link ConcurrencySystem} watches. Each built-in is present (with its tuning) or absent
 * (switched off); custom signals are evaluated alongside.
 *
 * <p>Ported from packages/basic-crawler/src/internals/autoscaling/snapshotter.ts ({@code LoadSignalsOptions}).
 */
public record LoadSignalsOptions(
        Optional<MemoryLoadSignal.Options> memory,
        Optional<SchedulerLagLoadSignal.Options> schedulerLag,
        Optional<CpuLoadSignal.Options> cpu,
        Optional<StorageBackendLoadSignal.Options> storageBackend,
        List<LoadSignal> custom) {

    public LoadSignalsOptions {
        custom = custom == null ? List.of() : List.copyOf(custom);
    }

    public static LoadSignalsOptions defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private Optional<MemoryLoadSignal.Options> memory = Optional.of(MemoryLoadSignal.Options.defaults());
        private Optional<SchedulerLagLoadSignal.Options> schedulerLag = Optional.of(SchedulerLagLoadSignal.Options.defaults());
        private Optional<CpuLoadSignal.Options> cpu = Optional.of(CpuLoadSignal.Options.defaults());
        private Optional<StorageBackendLoadSignal.Options> storageBackend = Optional.of(StorageBackendLoadSignal.Options.defaults());
        private final List<LoadSignal> custom = new ArrayList<>();

        public Builder memory(MemoryLoadSignal.Options v) { memory = Optional.of(v); return this; }
        public Builder memoryDisabled() { memory = Optional.empty(); return this; }
        public Builder schedulerLag(SchedulerLagLoadSignal.Options v) { schedulerLag = Optional.of(v); return this; }
        public Builder schedulerLagDisabled() { schedulerLag = Optional.empty(); return this; }
        public Builder cpu(CpuLoadSignal.Options v) { cpu = Optional.of(v); return this; }
        public Builder cpuDisabled() { cpu = Optional.empty(); return this; }
        public Builder storageBackend(StorageBackendLoadSignal.Options v) { storageBackend = Optional.of(v); return this; }
        public Builder storageBackendDisabled() { storageBackend = Optional.empty(); return this; }
        public Builder custom(LoadSignal signal) { custom.add(signal); return this; }
        public Builder custom(List<LoadSignal> signals) { custom.addAll(signals); return this; }
        /** Switches every built-in off (tests, or when only custom signals matter). */
        public Builder noBuiltins() { memory = Optional.empty(); schedulerLag = Optional.empty(); cpu = Optional.empty(); storageBackend = Optional.empty(); return this; }

        public LoadSignalsOptions build() {
            return new LoadSignalsOptions(memory, schedulerLag, cpu, storageBackend, custom);
        }
    }
}
