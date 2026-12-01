package net.taptech.jcrawler.basic.autoscaling;

import net.taptech.jcrawler.core.CrawlerScope;

import java.time.Duration;

/**
 * Handed to a signal on start: how much history to retain and the scope whose services (events, configuration,
 * storage backend, scheduler) it may use.
 *
 * <p>Ported from packages/basic-crawler/src/internals/autoscaling/load-signal.ts ({@code LoadSignalStartContext}).
 */
public record LoadSignalStartContext(Duration maxSampleWindow, CrawlerScope scope) {
}
