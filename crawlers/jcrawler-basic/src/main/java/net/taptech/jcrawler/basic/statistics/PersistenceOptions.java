package net.taptech.jcrawler.basic.statistics;

/** Whether periodic persistence to the key-value store is enabled. Ported from statistics.ts ({@code PersistenceOptions}). */
public record PersistenceOptions(boolean enable) {
    public static PersistenceOptions enabled() {
        return new PersistenceOptions(true);
    }

    public static PersistenceOptions disabled() {
        return new PersistenceOptions(false);
    }
}
