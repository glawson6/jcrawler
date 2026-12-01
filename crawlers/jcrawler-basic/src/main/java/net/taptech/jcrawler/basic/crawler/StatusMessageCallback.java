package net.taptech.jcrawler.basic.crawler;

import net.taptech.jcrawler.basic.statistics.StatisticState;

/** Custom status reporting; replaces the default periodic status message. Ported from basic-crawler.ts. */
@FunctionalInterface
public interface StatusMessageCallback {

    record StatusUpdate(BasicCrawler<?> crawler, StatisticState state, StatisticState previousState, String message) {
    }

    void onStatus(StatusUpdate update) throws Exception;
}
