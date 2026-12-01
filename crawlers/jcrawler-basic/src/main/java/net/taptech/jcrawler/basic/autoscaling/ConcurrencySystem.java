package net.taptech.jcrawler.basic.autoscaling;

import net.taptech.jcrawler.core.CrawlerScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The shareable governor behind {@link AutoscaledPool}s: combines live system load with a concurrency budget it
 * autoscales over time. Whoever builds it owns its lifecycle ({@link #start()} / {@link #stop()}, both idempotent).
 *
 * <p>Ported from packages/basic-crawler/src/internals/autoscaling/concurrency-system.ts.
 */
public final class ConcurrencySystem implements ConcurrencyGovernor, AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ConcurrencySystem.class);

    public record Options(
            int minConcurrency,
            int maxConcurrency,
            Optional<Integer> desiredConcurrency,
            double desiredConcurrencyRatio,
            double scaleUpStepRatio,
            double scaleDownStepRatio,
            Optional<Duration> loggingInterval,
            Duration autoscaleInterval,
            LoadSignalsOptions loadSignals,
            Duration snapshotHistory,
            Duration currentHistory,
            Optional<Integer> maxTasksPerMinute) {

        public Options {
            if (minConcurrency < 1) throw new IllegalArgumentException("minConcurrency must be >= 1");
            if (maxConcurrency < 1) throw new IllegalArgumentException("maxConcurrency must be >= 1");
            if (desiredConcurrency.isPresent() && desiredConcurrency.get() < 1) throw new IllegalArgumentException("desiredConcurrency must be >= 1");
            if (desiredConcurrencyRatio <= 0 || desiredConcurrencyRatio >= 1) throw new IllegalArgumentException("desiredConcurrencyRatio must be in (0, 1)");
            if (scaleUpStepRatio <= 0 || scaleUpStepRatio >= 1) throw new IllegalArgumentException("scaleUpStepRatio must be in (0, 1)");
            if (scaleDownStepRatio <= 0 || scaleDownStepRatio >= 1) throw new IllegalArgumentException("scaleDownStepRatio must be in (0, 1)");
            if (loggingInterval.isPresent() && !loggingInterval.get().isPositive()) throw new IllegalArgumentException("loggingInterval must be > 0");
            if (!autoscaleInterval.isPositive()) throw new IllegalArgumentException("autoscaleInterval must be > 0");
            if (maxTasksPerMinute.isPresent() && maxTasksPerMinute.get() < 1) throw new IllegalArgumentException("maxTasksPerMinute must be >= 1");
            loadSignals = loadSignals == null ? LoadSignalsOptions.defaults() : loadSignals;
        }

        public static Options defaults() {
            return builder().build();
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private int minConcurrency = 1;
            private int maxConcurrency = 200;
            private Integer desiredConcurrency;
            private double desiredConcurrencyRatio = 0.9;
            private double scaleUpStepRatio = 0.05;
            private double scaleDownStepRatio = 0.05;
            private Duration loggingInterval = Duration.ofSeconds(60);
            private Duration autoscaleInterval = Duration.ofSeconds(10);
            private LoadSignalsOptions loadSignals = LoadSignalsOptions.defaults();
            private Duration snapshotHistory = SystemStatus.DEFAULT_SNAPSHOT_HISTORY;
            private Duration currentHistory = SystemStatus.DEFAULT_CURRENT_HISTORY;
            private Integer maxTasksPerMinute;

            public Builder minConcurrency(int v) { minConcurrency = v; return this; }
            public Builder maxConcurrency(int v) { maxConcurrency = v; return this; }
            public Builder desiredConcurrency(Integer v) { desiredConcurrency = v; return this; }
            public Builder desiredConcurrencyRatio(double v) { desiredConcurrencyRatio = v; return this; }
            public Builder scaleUpStepRatio(double v) { scaleUpStepRatio = v; return this; }
            public Builder scaleDownStepRatio(double v) { scaleDownStepRatio = v; return this; }
            public Builder loggingInterval(Duration v) { loggingInterval = v; return this; }
            public Builder autoscaleInterval(Duration v) { autoscaleInterval = v; return this; }
            public Builder loadSignals(LoadSignalsOptions v) { loadSignals = v; return this; }
            public Builder snapshotHistory(Duration v) { snapshotHistory = v; return this; }
            public Builder currentHistory(Duration v) { currentHistory = v; return this; }
            public Builder maxTasksPerMinute(Integer v) { maxTasksPerMinute = v; return this; }

            public Options build() {
                return new Options(minConcurrency, maxConcurrency, Optional.ofNullable(desiredConcurrency), desiredConcurrencyRatio,
                        scaleUpStepRatio, scaleDownStepRatio, Optional.ofNullable(loggingInterval), autoscaleInterval, loadSignals,
                        snapshotHistory, currentHistory, Optional.ofNullable(maxTasksPerMinute));
            }
        }
    }

    private final CrawlerScope scope;
    private final Options options;
    private final ReentrantLock lock = new ReentrantLock();
    private final Snapshotter snapshotter;
    private final List<LoadSignal> customSignals;
    private final SystemStatus systemStatus;

    private int minConcurrency;
    private int maxConcurrency;
    private int desiredConcurrency;
    private int currentConcurrency;
    private final int[] tasksPerMinute = new int[60];
    private Long lastLoggingTime;
    private volatile boolean running;
    private boolean started;
    private boolean warnedAboutQueryWhileStopped;
    private ScheduledFuture<?> autoscaleTimer;
    private ScheduledFuture<?> perSecondTimer;

    public ConcurrencySystem(CrawlerScope scope) {
        this(Options.defaults(), scope);
    }

    public ConcurrencySystem(Options options, CrawlerScope scope) {
        this.scope = scope;
        this.options = options;
        this.minConcurrency = options.minConcurrency();
        this.maxConcurrency = options.maxConcurrency();
        this.desiredConcurrency = options.desiredConcurrency().orElse(options.minConcurrency());
        clampDesiredConcurrency();
        this.snapshotter = new Snapshotter(options.loadSignals());
        this.customSignals = new ArrayList<>(options.loadSignals().custom());
        List<LoadSignal> all = new ArrayList<>(snapshotter.getLoadSignals());
        all.addAll(customSignals);
        this.systemStatus = new SystemStatus(all, options.currentHistory(), options.snapshotHistory());
    }

    public Options options() {
        return options;
    }

    public int minConcurrency() {
        lock.lock();
        try {
            return minConcurrency;
        } finally {
            lock.unlock();
        }
    }

    public void setMinConcurrency(int value) {
        if (value < 1) {
            throw new IllegalArgumentException("minConcurrency must be >= 1");
        }
        lock.lock();
        try {
            minConcurrency = value;
            clampDesiredConcurrency();
        } finally {
            lock.unlock();
        }
    }

    public int maxConcurrency() {
        lock.lock();
        try {
            return maxConcurrency;
        } finally {
            lock.unlock();
        }
    }

    /** Lowering it below the desired concurrency pulls that down too. */
    public void setMaxConcurrency(int value) {
        if (value < 1) {
            throw new IllegalArgumentException("maxConcurrency must be >= 1");
        }
        lock.lock();
        try {
            maxConcurrency = value;
            clampDesiredConcurrency();
        } finally {
            lock.unlock();
        }
    }

    private void clampDesiredConcurrency() {
        int atLeastMin = Math.max(desiredConcurrency, minConcurrency);
        desiredConcurrency = Math.min(atLeastMin, maxConcurrency);
    }

    @Override
    public int desiredConcurrency() {
        lock.lock();
        try {
            return desiredConcurrency;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public int currentConcurrency() {
        lock.lock();
        try {
            return currentConcurrency;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    public Optional<Integer> maxTasksPerMinute() {
        return options.maxTasksPerMinute();
    }

    /** Boots signals and timers. Idempotent; unwinds fully if a signal fails to start. */
    public void start() {
        lock.lock();
        try {
            if (started) {
                return;
            }
            started = true;
            java.util.Arrays.fill(tasksPerMinute, 0);
            lastLoggingTime = null;
            warnedAboutQueryWhileStopped = false;
            try {
                LoadSignalStartContext ctx = new LoadSignalStartContext(systemStatus.maxSampleWindow(), scope);
                snapshotter.start(ctx);
                for (LoadSignal s : customSignals) {
                    s.start(ctx);
                }
                long autoscaleMillis = options.autoscaleInterval().toMillis();
                autoscaleTimer = scope.scheduler().scheduleAtFixedRate(this::autoscaleSafely, autoscaleMillis, autoscaleMillis, TimeUnit.MILLISECONDS);
                if (options.maxTasksPerMinute().isPresent()) {
                    perSecondTimer = scope.scheduler().scheduleAtFixedRate(this::shiftTasksPerMinute, 1000, 1000, TimeUnit.MILLISECONDS);
                }
                running = true;
            } catch (RuntimeException e) {
                started = false;
                shutDown();
                throw e;
            }
        } finally {
            lock.unlock();
        }
    }

    /** Stops signals and timers. Idempotent; safe when never started. */
    public void stop() {
        lock.lock();
        try {
            if (!started) {
                return;
            }
            started = false;
            running = false;
            shutDown();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void close() {
        stop();
    }

    private void shutDown() {
        if (autoscaleTimer != null) {
            autoscaleTimer.cancel(false);
            autoscaleTimer = null;
        }
        if (perSecondTimer != null) {
            perSecondTimer.cancel(false);
            perSecondTimer = null;
        }
        snapshotter.stop();
        for (LoadSignal s : customSignals) {
            try {
                s.stop();
            } catch (RuntimeException e) {
                LOG.warn("Load signal {} failed to stop: {}", s.name(), e.toString());
            }
        }
    }

    private void warnIfNotRunning() {
        if (running || warnedAboutQueryWhileStopped) {
            return;
        }
        warnedAboutQueryWhileStopped = true;
        LOG.warn("Capacity is being queried on a ConcurrencySystem that is not running, so system load is no longer being "
                + "monitored and the concurrency will no longer be adjusted. Whoever creates a ConcurrencySystem owns its "
                + "lifecycle: call concurrencySystem.stop() only once every pool and crawler borrowing it has finished.");
    }

    @Override
    public boolean hasCapacityForTask(ConcurrencyConsumer consumer) {
        lock.lock();
        try {
            warnIfNotRunning();
            if (currentConcurrency >= desiredConcurrency) {
                return false;
            }
            SystemStatusInfo status = systemStatus.getCurrentStatus();
            return status.isSystemIdle() || currentConcurrency < minConcurrency;
        } finally {
            lock.unlock();
        }
    }

    private boolean isOverMaxTasksPerMinute() {
        if (options.maxTasksPerMinute().isEmpty()) {
            return false;
        }
        int sum = 0;
        for (int n : tasksPerMinute) {
            sum += n;
        }
        return sum >= options.maxTasksPerMinute().get();
    }

    @Override
    public boolean tryRegisterTaskStart(ConcurrencyConsumer consumer, String taskId) {
        lock.lock();
        try {
            if (!hasCapacityForTask(consumer)) {
                return false;
            }
            if (isOverMaxTasksPerMinute()) {
                return false;
            }
            currentConcurrency++;
            tasksPerMinute[0]++;
            return true;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void registerTaskEnd(ConcurrencyConsumer consumer, String taskId) {
        lock.lock();
        try {
            currentConcurrency--;
        } finally {
            lock.unlock();
        }
    }

    /** The per-signal verdicts over the task-gating window. */
    public SystemStatusInfo getCurrentStatus() {
        return systemStatus.getCurrentStatus();
    }

    public SystemStatusInfo getHistoricalStatus() {
        return systemStatus.getHistoricalStatus();
    }

    private void autoscaleSafely() {
        try {
            autoscale();
        } catch (RuntimeException e) {
            LOG.warn("Autoscale tick failed: {}", e.toString(), e);
        }
    }

    /** One autoscaling tick (exposed for tests). */
    public void autoscale() {
        lock.lock();
        try {
            if (isOverMaxTasksPerMinute()) {
                return;
            }
            SystemStatusInfo status = systemStatus.getHistoricalStatus();
            boolean idle = status.isSystemIdle();
            boolean notAtMax = desiredConcurrency < maxConcurrency;
            int minCurrent = (int) Math.floor(desiredConcurrency * options.desiredConcurrencyRatio());
            boolean reachingDesired = currentConcurrency >= minCurrent;
            if (idle && notAtMax && reachingDesired) {
                int step = (int) Math.ceil(desiredConcurrency * options.scaleUpStepRatio());
                int old = desiredConcurrency;
                desiredConcurrency = Math.min(maxConcurrency, desiredConcurrency + step);
                LOG.debug("scaling up {} -> {}", old, desiredConcurrency);
            }
            boolean overloaded = !idle;
            boolean notAtMin = desiredConcurrency > minConcurrency;
            if (overloaded && notAtMin) {
                int step = (int) Math.ceil(desiredConcurrency * options.scaleDownStepRatio());
                int old = desiredConcurrency;
                desiredConcurrency = Math.max(minConcurrency, desiredConcurrency - step);
                LOG.debug("scaling down {} -> {}", old, desiredConcurrency);
            }
            if (options.loggingInterval().isPresent()) {
                long now = System.currentTimeMillis();
                long interval = options.loggingInterval().get().toMillis();
                if (lastLoggingTime == null) {
                    lastLoggingTime = now;
                } else if (now > lastLoggingTime + interval) {
                    lastLoggingTime = now;
                    LOG.info("state currentConcurrency={} desiredConcurrency={} systemIdle={}", currentConcurrency, desiredConcurrency, idle);
                }
            }
        } finally {
            lock.unlock();
        }
    }

    /** Ages the per-minute window by one second (exposed for tests). */
    public void shiftTasksPerMinute() {
        lock.lock();
        try {
            System.arraycopy(tasksPerMinute, 0, tasksPerMinute, 1, tasksPerMinute.length - 1);
            tasksPerMinute[0] = 0;
        } finally {
            lock.unlock();
        }
    }
}
