package net.taptech.jcrawler.basic.autoscaling;

import net.taptech.jcrawler.basic.errors.PoolPauseTimeoutException;
import net.taptech.jcrawler.core.CancellationToken;
import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.core.TaskRunner;
import net.taptech.jcrawler.core.TimeBudget;
import net.taptech.jcrawler.core.TimeoutPolicy;
import net.taptech.jcrawler.errors.CriticalException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Runs tasks in parallel while the governor reports free capacity. A dispatcher loop (on a virtual thread) asks
 * {@code isTaskReady}, books a slot and launches the task on another virtual thread; when no task is ready and
 * nothing of this pool's is in flight, {@code isFinished} decides whether {@link #run()} returns. A task failure
 * fails the run.
 *
 * <p>Ported from packages/basic-crawler/src/internals/autoscaling/autoscaled-pool.ts.
 */
public final class AutoscaledPool {

    private static final Logger LOG = LoggerFactory.getLogger(AutoscaledPool.class);

    public record Options(
            TaskFunction runTask,
            Callable<Boolean> isTaskReady,
            Callable<Boolean> isFinished,
            Duration maybeRunInterval,
            Duration taskTimeout,
            ConcurrencyGovernor governor,
            ConcurrencyConsumer consumer,
            CrawlerScope scope) {

        public Options {
            if (runTask == null || isTaskReady == null || isFinished == null) throw new IllegalArgumentException("runTask, isTaskReady and isFinished are required");
            if (governor == null) throw new IllegalArgumentException("governor is required");
            if (consumer == null) throw new IllegalArgumentException("consumer is required");
            if (scope == null) throw new IllegalArgumentException("scope is required");
            maybeRunInterval = maybeRunInterval == null ? Duration.ofMillis(500) : maybeRunInterval;
            if (!maybeRunInterval.isPositive()) throw new IllegalArgumentException("maybeRunInterval must be > 0");
            taskTimeout = taskTimeout == null ? Duration.ZERO : taskTimeout;
            if (taskTimeout.isNegative()) throw new IllegalArgumentException("taskTimeout must be >= 0");
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private TaskFunction runTask;
            private Callable<Boolean> isTaskReady;
            private Callable<Boolean> isFinished;
            private Duration maybeRunInterval;
            private Duration taskTimeout;
            private ConcurrencyGovernor governor;
            private ConcurrencyConsumer consumer;
            private CrawlerScope scope;

            public Builder runTask(TaskFunction v) { runTask = v; return this; }
            public Builder isTaskReady(Callable<Boolean> v) { isTaskReady = v; return this; }
            public Builder isFinished(Callable<Boolean> v) { isFinished = v; return this; }
            public Builder maybeRunInterval(Duration v) { maybeRunInterval = v; return this; }
            public Builder taskTimeout(Duration v) { taskTimeout = v; return this; }
            public Builder governor(ConcurrencyGovernor v) { governor = v; return this; }
            public Builder consumer(ConcurrencyConsumer v) { consumer = v; return this; }
            public Builder scope(CrawlerScope v) { scope = v; return this; }

            public Options build() {
                return new Options(runTask, isTaskReady, isFinished, maybeRunInterval, taskTimeout, governor, consumer, scope);
            }
        }
    }

    private final Options options;
    private final TaskRunner taskRunner;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition wake = lock.newCondition();
    private final AtomicInteger ownConcurrency = new AtomicInteger();
    private final AtomicLong nextTaskId = new AtomicLong();
    private volatile boolean stopped;
    private volatile boolean queryingIsTaskReady;
    private volatile boolean queryingIsFinished;
    private volatile boolean wakeRequested;
    private volatile CompletableFuture<Void> outcome;

    public AutoscaledPool(Options options) {
        this.options = options;
        this.taskRunner = new TaskRunner(options.scope().virtualExecutor(), TimeoutPolicy.ABANDON);
    }

    public ConcurrencyGovernor governor() {
        return options.governor();
    }

    public int desiredConcurrency() {
        return options.governor().desiredConcurrency();
    }

    public int currentConcurrency() {
        return options.governor().currentConcurrency();
    }

    /** This pool's own in-flight tasks. */
    public int ownConcurrency() {
        return ownConcurrency.get();
    }

    /** Blocks until finished or aborted; rethrows the first task/predicate failure. */
    public void run() {
        if (!options.governor().isRunning()) {
            throw new CriticalException("The ConcurrencySystem this AutoscaledPool borrows has not been started, so system load would "
                    + "not be monitored and the concurrency would never be adjusted. Whoever creates a ConcurrencySystem owns its "
                    + "lifecycle: call concurrencySystem.start() before running the pools or crawlers that use it, and "
                    + "concurrencySystem.stop() once they are all done.");
        }
        CompletableFuture<Void> future = new CompletableFuture<>();
        outcome = future;
        options.scope().virtualExecutor().execute(() -> dispatchLoop(future));
        try {
            future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            stopped = true;
            throw new CriticalException("Interrupted while running the pool", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw new TaskRunner.TaskFailedException(cause);
        } finally {
            destroy();
        }
    }

    private void dispatchLoop(CompletableFuture<Void> future) {
        CrawlerScope scope = options.scope();
        while (!future.isDone()) {
            boolean started;
            try {
                started = scope.run(this::maybeRunTask);
            } catch (RuntimeException e) {
                fail(e);
                return;
            }
            if (started) {
                continue; // build up concurrency immediately
            }
            lock.lock();
            try {
                if (!wakeRequested && !future.isDone()) {
                    wake.await(options.maybeRunInterval().toNanos(), TimeUnit.NANOSECONDS);
                }
                wakeRequested = false;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } finally {
                lock.unlock();
            }
        }
    }

    /** Aborts the run: {@link #run()} returns, no new tasks start, running ones are left alone. */
    public void abort() {
        stopped = true;
        CompletableFuture<Void> f = outcome;
        if (f != null) {
            f.complete(null);
        }
        signal();
    }

    /** Stops starting tasks and waits for this pool's in-flight ones; throws after {@code timeout}. */
    public void pause(Optional<Duration> timeout) {
        if (stopped) {
            return;
        }
        stopped = true;
        long deadline = timeout.map(t -> System.nanoTime() + t.toNanos()).orElse(Long.MAX_VALUE);
        while (ownConcurrency.get() > 0) {
            if (System.nanoTime() > deadline) {
                throw new PoolPauseTimeoutException("The pool's running tasks did not finish in "
                        + timeout.get().toSeconds() + " secs after pool.pause() invocation.");
            }
            try {
                Thread.sleep(Math.min(options.maybeRunInterval().toMillis(), 50));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    public void resume() {
        stopped = false;
        signal();
    }

    /** Checks for ready tasks now instead of waiting for the next tick. */
    public void notifyNow() {
        signal();
    }

    private void signal() {
        lock.lock();
        try {
            wakeRequested = true;
            wake.signalAll();
        } finally {
            lock.unlock();
        }
    }

    private void fail(Throwable error) {
        CompletableFuture<Void> f = outcome;
        if (f != null && !f.isDone()) {
            if (!(error instanceof CriticalException)) {
                LOG.error("Task failed: {}", error.toString(), error);
            }
            f.completeExceptionally(error);
        }
        signal();
    }

    /** One dispatch attempt; returns true when a task was started. Runs on the dispatcher thread only. */
    private boolean maybeRunTask() {
        CompletableFuture<Void> future = outcome;
        if (future == null || future.isDone() || stopped) {
            return false;
        }
        if (queryingIsTaskReady) {
            return false;
        }
        if (!options.governor().hasCapacityForTask(options.consumer())) {
            maybeFinish();
            return false;
        }
        boolean ready;
        queryingIsTaskReady = true;
        try {
            ready = Boolean.TRUE.equals(options.isTaskReady().call());
        } catch (Exception e) {
            LOG.error("isTaskReadyFunction failed", e);
            fail(e);
            return false;
        } finally {
            queryingIsTaskReady = false;
        }
        if (!ready) {
            maybeFinish();
            return false;
        }
        String taskId = String.valueOf(nextTaskId.getAndIncrement());
        if (!options.governor().tryRegisterTaskStart(options.consumer(), taskId)) {
            return false;
        }
        ownConcurrency.incrementAndGet();
        CrawlerScope scope = options.scope();
        options.scope().virtualExecutor().execute(() -> {
            try {
                scope.run(() -> {
                    runTask(taskId);
                    return null;
                });
                signal(); // run the next one after this finished (only on success, as Crawlee does)
            } catch (Throwable t) {
                fail(t instanceof TaskRunner.TaskFailedException tf && tf.getCause() != null ? tf.getCause() : t);
            } finally {
                options.governor().registerTaskEnd(options.consumer(), taskId);
                ownConcurrency.decrementAndGet();
                signal();
            }
        });
        return true;
    }

    private void runTask(String taskId) throws Exception {
        if (options.taskTimeout().isPositive()) {
            taskRunner.run(TimeBudget.of(options.taskTimeout()), CancellationToken.create(),
                    "runTaskFunction timed out after " + options.taskTimeout().toMillis() / 1000.0 + " seconds.",
                    () -> {
                        options.runTask().run(taskId);
                        return null;
                    });
        } else {
            options.runTask().run(taskId);
        }
    }

    private void maybeFinish() {
        if (queryingIsFinished || ownConcurrency.get() > 0) {
            return;
        }
        queryingIsFinished = true;
        try {
            boolean finished = Boolean.TRUE.equals(options.isFinished().call());
            CompletableFuture<Void> f = outcome;
            if (finished && f != null) {
                f.complete(null);
            }
        } catch (Exception e) {
            LOG.error("isFinishedFunction failed", e);
            fail(e);
        } finally {
            queryingIsFinished = false;
        }
    }

    private void destroy() {
        stopped = true;
        signal();
    }
}
