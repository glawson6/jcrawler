package net.taptech.jcrawler.basic.autoscaling;

/** Verdict of one load signal over a sample window. Ported from packages/core/src/events (LoadSignalInfo). */
public record LoadSignalInfo(boolean isOverloaded, double limitRatio, double actualRatio) {

    public static LoadSignalInfo idle() {
        return new LoadSignalInfo(false, 0, 0);
    }
}
