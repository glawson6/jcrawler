package net.taptech.jcrawler.basic.autoscaling;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Time-windowed, self-pruning store of snapshots. Thread-safe.
 *
 * <p>Ported from packages/basic-crawler/src/internals/autoscaling/load-signal.ts ({@code SnapshotStore}).
 */
public final class SnapshotStore<T extends LoadSnapshot> {

    private final List<T> snapshots = new ArrayList<>();
    private long historyMillis = Long.MAX_VALUE;

    public synchronized void useSampleWindow(Duration maxSampleWindow) {
        historyMillis = maxSampleWindow.toMillis();
    }

    public synchronized void push(T snapshot) {
        push(snapshot, snapshot.createdAt());
    }

    public synchronized void push(T snapshot, Instant now) {
        int old = 0;
        for (T s : snapshots) {
            if (now.toEpochMilli() - s.createdAt().toEpochMilli() > historyMillis) {
                old++;
            } else {
                break;
            }
        }
        if (old > 0) {
            snapshots.subList(0, old).clear();
        }
        snapshots.add(snapshot);
    }

    /** Snapshots whose age relative to the newest one is within {@code window}; everything when empty. */
    public synchronized List<T> getSample(Optional<Duration> window) {
        if (window.isEmpty() || snapshots.isEmpty()) {
            return new ArrayList<>(snapshots);
        }
        long millis = window.get().toMillis();
        long latest = snapshots.get(snapshots.size() - 1).createdAt().toEpochMilli();
        int start = snapshots.size();
        while (start > 0 && latest - snapshots.get(start - 1).createdAt().toEpochMilli() <= millis) {
            start--;
        }
        return new ArrayList<>(snapshots.subList(start, snapshots.size()));
    }

    public synchronized List<T> getAll() {
        return new ArrayList<>(snapshots);
    }

    public synchronized Optional<T> last() {
        return snapshots.isEmpty() ? Optional.empty() : Optional.of(snapshots.get(snapshots.size() - 1));
    }

    public synchronized void clear() {
        snapshots.clear();
    }
}
