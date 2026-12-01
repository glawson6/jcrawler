package net.taptech.jcrawler.basic.autoscaling;

import java.util.List;

/**
 * Shared evaluation: time-weighted average of overloaded snapshots compared with the signal's ratio.
 *
 * <p>Ported from packages/basic-crawler/src/internals/autoscaling/load-signal.ts
 * ({@code evaluateLoadSignalSample}) and weighted-avg.ts.
 */
public final class LoadSignals {

    private LoadSignals() {
    }

    public static LoadSignalInfo evaluate(List<? extends LoadSnapshot> sample, double overloadedRatio) {
        if (sample.isEmpty()) {
            return new LoadSignalInfo(false, overloadedRatio, 0);
        }
        double avg;
        if (sample.size() == 1) {
            avg = sample.get(0).isOverloaded() ? 1 : 0;
        } else {
            double weightedSum = 0;
            double weightSum = 0;
            for (int i = 1; i < sample.size(); i++) {
                LoadSnapshot previous = sample.get(i - 1);
                LoadSnapshot current = sample.get(i);
                long weight = current.createdAt().toEpochMilli() - previous.createdAt().toEpochMilli();
                if (weight == 0) {
                    weight = 1; // zero-length intervals (sync) must still count
                }
                weightedSum += (current.isOverloaded() ? 1 : 0) * (double) weight;
                weightSum += weight;
            }
            avg = weightedSum / weightSum;
        }
        return new LoadSignalInfo(avg > overloadedRatio, overloadedRatio, Math.round(avg * 1000) / 1000.0);
    }

    public static double weightedAverage(double[] values, double[] weights) {
        double sum = 0;
        double weightSum = 0;
        for (int i = 0; i < values.length; i++) {
            sum += values[i] * weights[i];
            weightSum += weights[i];
        }
        return sum / weightSum;
    }
}
