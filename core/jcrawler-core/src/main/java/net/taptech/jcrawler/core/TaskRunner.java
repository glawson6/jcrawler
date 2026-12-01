package net.taptech.jcrawler.core;

import net.taptech.jcrawler.errors.RequestTimeoutException;
import net.taptech.jcrawler.storage.StorageTransaction;
import net.taptech.jcrawler.storage.StorageTransactions;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs a body on a virtual thread (re-binding the caller's {@link CrawlerScope} and storage transaction) and
 * waits for it within a {@link TimeBudget}. On expiry the body is
 * abandoned (or interrupted under {@link TimeoutPolicy#INTERRUPT}), the token is cancelled and a
 * {@link RequestTimeoutException} is thrown. Waiting re-checks the budget, so {@link TimeBudget#extend}
 * from inside the body keeps the wait alive.
 */
public final class TaskRunner {

    private final ExecutorService executor;
    private final TimeoutPolicy policy;
    private final AtomicInteger abandoned = new AtomicInteger();

    public TaskRunner(ExecutorService executor, TimeoutPolicy policy) {
        this.executor = executor;
        this.policy = policy;
    }

    public TimeoutPolicy policy() {
        return policy;
    }

    /** Number of timed-out tasks whose threads are still running. */
    public int abandonedTasks() {
        return abandoned.get();
    }

    public <T> T run(TimeBudget budget, CancellationToken token, String timeoutMessage, Callable<T> body) {
        CrawlerScope scope = CrawlerScope.currentOrNull();
        StorageTransaction transaction = StorageTransactions.currentIncludingClosed().orElse(null);
        boolean[] timedOut = new boolean[1];
        Future<T> future = executor.submit(() -> {
            try {
                // re-bind the ambient scope and storage transaction on the task thread (Crawlee's AsyncLocalStorage)
                Callable<T> bound = transaction == null ? body : () -> StorageTransactions.runIn(transaction, body);
                return scope == null ? bound.call() : scope.run(bound);
            } finally {
                synchronized (timedOut) {
                    if (timedOut[0]) {
                        abandoned.decrementAndGet();
                    }
                }
            }
        });
        while (true) {
            Duration remaining = budget.remaining();
            try {
                if (budget.isUnbounded()) {
                    return future.get();
                }
                return future.get(Math.max(1, remaining.toNanos()), TimeUnit.NANOSECONDS);
            } catch (TimeoutException e) {
                if (!budget.expired()) {
                    continue; // extended while waiting
                }
                synchronized (timedOut) {
                    if (!future.isDone()) {
                        timedOut[0] = true;
                        abandoned.incrementAndGet();
                    }
                }
                token.cancel(timeoutMessage);
                if (policy == TimeoutPolicy.INTERRUPT) {
                    future.cancel(true);
                }
                throw new RequestTimeoutException(timeoutMessage);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                token.cancel("interrupted");
                future.cancel(policy == TimeoutPolicy.INTERRUPT);
                throw new RequestTimeoutException("Interrupted while waiting for task", e);
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof RuntimeException re) {
                    throw re;
                }
                if (cause instanceof Error err) {
                    throw err;
                }
                throw new TaskFailedException(cause);
            }
        }
    }

    /** Wraps a checked exception thrown by a task body. */
    public static final class TaskFailedException extends RuntimeException {
        public TaskFailedException(Throwable cause) {
            super(cause.getMessage(), cause);
        }
    }
}
