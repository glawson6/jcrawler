package net.taptech.jcrawler.basic.crawler;

import java.util.Optional;

/** Options of {@code BasicCrawler.setStatusMessage}. Ported from basic-crawler.ts ({@code SetStatusMessageOptions}). */
public record StatusMessageOptions(Optional<Boolean> isStatusMessageTerminal, Level level) {

    public enum Level { DEBUG, INFO, WARNING, ERROR }

    public static StatusMessageOptions debug() {
        return new StatusMessageOptions(Optional.empty(), Level.DEBUG);
    }

    public static StatusMessageOptions info() {
        return new StatusMessageOptions(Optional.empty(), Level.INFO);
    }

    public static StatusMessageOptions terminal(Level level) {
        return new StatusMessageOptions(Optional.of(true), level);
    }
}
