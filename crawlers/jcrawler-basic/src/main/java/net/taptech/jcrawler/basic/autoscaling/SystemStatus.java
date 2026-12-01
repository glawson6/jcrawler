package net.taptech.jcrawler.basic.autoscaling;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Evaluates every signal over two windows: a short one gating task dispatch ({@link #getCurrentStatus}) and a
 * longer one driving autoscaling ({@link #getHistoricalStatus}).
 *
 * <p>Ported from packages/basic-crawler/src/internals/autoscaling/system-status.ts.
 */
public final class SystemStatus {

    public static final Duration DEFAULT_CURRENT_HISTORY = Duration.ofSeconds(5);
    public static final Duration DEFAULT_SNAPSHOT_HISTORY = Duration.ofSeconds(30);

    private static final Set<String> BUILTIN = Set.of(LoadSignal.MEMORY, LoadSignal.SCHEDULER_LAG, LoadSignal.CPU, LoadSignal.STORAGE_BACKEND);

    private final Duration currentHistory;
    private final Duration history;
    private final List<LoadSignal> signals;

    public SystemStatus(List<LoadSignal> signals, Duration currentHistory, Duration history) {
        this.currentHistory = currentHistory == null ? DEFAULT_CURRENT_HISTORY : currentHistory;
        this.history = history == null ? DEFAULT_SNAPSHOT_HISTORY : history;
        this.signals = new ArrayList<>(signals);
        assertUniqueNames();
    }

    private void assertUniqueNames() {
        Set<String> seen = new HashSet<>();
        for (LoadSignal s : signals) {
            if (!seen.add(s.name())) {
                String hint = BUILTIN.contains(s.name())
                        ? "it is the name of a built-in signal. To replace that signal, switch it off in LoadSignalsOptions and keep your implementation in custom; to run yours alongside it, give it a different name."
                        : "two custom signals cannot share a name - rename one of them.";
                throw new IllegalArgumentException("Duplicate load signal name \"" + s.name() + "\": " + hint);
            }
        }
    }

    /** Widest window any signal is queried with, hence how much history signals retain. */
    public Duration maxSampleWindow() {
        return currentHistory.compareTo(history) > 0 ? currentHistory : history;
    }

    public List<LoadSignal> signals() {
        return List.copyOf(signals);
    }

    public SystemStatusInfo getCurrentStatus() {
        return evaluate(currentHistory);
    }

    public SystemStatusInfo getHistoricalStatus() {
        return evaluate(history);
    }

    private SystemStatusInfo evaluate(Duration window) {
        boolean idle = true;
        LoadSignalInfo mem = LoadSignalInfo.idle();
        LoadSignalInfo lag = LoadSignalInfo.idle();
        LoadSignalInfo cpu = LoadSignalInfo.idle();
        LoadSignalInfo storage = LoadSignalInfo.idle();
        Map<String, LoadSignalInfo> custom = new LinkedHashMap<>();
        for (LoadSignal s : signals) {
            LoadSignalInfo info = LoadSignals.evaluate(s.getSample(Optional.of(window)), s.overloadedRatio());
            if (info.isOverloaded()) {
                idle = false;
            }
            switch (s.name()) {
                case LoadSignal.MEMORY -> mem = info;
                case LoadSignal.SCHEDULER_LAG -> lag = info;
                case LoadSignal.CPU -> cpu = info;
                case LoadSignal.STORAGE_BACKEND -> storage = info;
                default -> custom.put(s.name(), info);
            }
        }
        return new SystemStatusInfo(idle, mem, lag, cpu, storage, Map.copyOf(custom));
    }
}
