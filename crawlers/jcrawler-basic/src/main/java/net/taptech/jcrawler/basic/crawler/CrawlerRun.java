package net.taptech.jcrawler.basic.crawler;

import net.taptech.jcrawler.basic.autoscaling.AutoscaledPool;
import net.taptech.jcrawler.core.CrawlerScope;
import org.slf4j.Logger;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Everything that belongs to one {@code crawler.run()}: the task loop, stop/pause bookkeeping and wake-ups.
 * A fresh one per run keeps per-run state from leaking across runs.
 *
 * <p>Ported from packages/basic-crawler/src/internals/crawler-run.ts.
 */
public final class CrawlerRun {

    private final Logger log;
    private final CrawlerScope scope;
    private final AutoscaledPool pool;
    private final Set<String> loggedOnce = new HashSet<>();
    private final Object wakeLock = new Object();
    private volatile boolean stopRequested;
    private volatile boolean dispatching;
    private volatile boolean ended;
    private volatile boolean finished;
    private ScheduledFuture<?> wakeTimer;
    private long wakeAtMillis;

    public CrawlerRun(Logger log, CrawlerScope scope, AutoscaledPool pool) {
        this.log = log;
        this.scope = scope;
        this.pool = pool;
    }

    public AutoscaledPool pool() {
        return pool;
    }

    /** Runs the task loop until the crawl is over or aborted. */
    public void dispatchRequests() {
        if (ended) {
            return;
        }
        dispatching = true;
        try {
            pool.run();
        } finally {
            dispatching = false;
        }
    }

    public boolean isLive() {
        return !finished;
    }

    public boolean isDispatching() {
        return dispatching;
    }

    public boolean stopRequested() {
        return stopRequested;
    }

    /** Asks the run to stop taking new requests; only the first call logs the reason. */
    public void stop(String reason) {
        if (stopRequested) {
            return;
        }
        log.info(reason);
        stopRequested = true;
    }

    public void pause(Optional<Duration> timeout) {
        pool.pause(timeout);
    }

    public void resume() {
        pool.resume();
    }

    public void abort() {
        pool.abort();
    }

    public void logOnce(String key, String message) {
        synchronized (loggedOnce) {
            if (!loggedOnce.add(key)) {
                return;
            }
        }
        log.info(message);
    }

    /** Nudges the task loop at {@code readyAt}; only an earlier wake-up replaces a pending one. */
    public void scheduleWake(Instant readyAt) {
        if (ended) {
            return;
        }
        long at = readyAt.toEpochMilli();
        synchronized (wakeLock) {
            if (wakeTimer != null) {
                if (wakeAtMillis <= at) {
                    return;
                }
                wakeTimer.cancel(false);
            }
            wakeAtMillis = at;
            long delay = Math.max(0, at - System.currentTimeMillis());
            wakeTimer = scope.scheduler().schedule(() -> {
                synchronized (wakeLock) {
                    wakeTimer = null;
                }
                pool.notifyNow();
            }, delay, TimeUnit.MILLISECONDS);
        }
    }

    /** Ends the run: drops a pending wake-up and aborts the task loop. Idempotent. */
    public void end() {
        if (ended) {
            return;
        }
        ended = true;
        synchronized (wakeLock) {
            if (wakeTimer != null) {
                wakeTimer.cancel(false);
                wakeTimer = null;
            }
        }
        pool.abort();
    }

    /** Ends the run and marks it as history. */
    public void finish() {
        end();
        finished = true;
    }
}
