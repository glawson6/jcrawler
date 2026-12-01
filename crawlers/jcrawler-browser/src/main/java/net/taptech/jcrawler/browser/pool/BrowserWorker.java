package net.taptech.jcrawler.browser.pool;

import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.storage.StorageTransaction;
import net.taptech.jcrawler.storage.StorageTransactions;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The single platform thread that owns one browser. All automation-library calls for that browser run here;
 * {@link #run} re-binds the caller's {@link CrawlerScope} and storage transaction so handlers behave as on a task
 * thread.
 */
public final class BrowserWorker implements AutoCloseable {

    private static final AtomicInteger COUNTER = new AtomicInteger();

    private final ExecutorService executor;
    private volatile Thread thread;
    private final AtomicInteger busy = new AtomicInteger();
    private volatile boolean closed;

    public BrowserWorker(String name) {
        String threadName = "jcrawler-browser-" + name + "-" + COUNTER.incrementAndGet();
        this.executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(() -> {
                thread = Thread.currentThread();
                r.run();
            }, threadName);
            t.setDaemon(true);
            return t;
        });
    }

    public boolean isWorkerThread() {
        return Thread.currentThread() == thread;
    }

    /** True while a task is executing (or queued) on this worker. */
    public boolean isBusy() {
        return busy.get() > 0;
    }

    public boolean isClosed() {
        return closed;
    }

    /** Runs {@code body} on the worker thread (inline when already there) and waits for it. */
    public <T> T run(Callable<T> body) throws Exception {
        if (isWorkerThread()) {
            return body.call();
        }
        return await(submit(body), null);
    }

    /** Like {@link #run} but gives up waiting after {@code timeout} (the task keeps running and the worker stays busy). */
    public <T> T run(Callable<T> body, Duration timeout) throws Exception {
        if (isWorkerThread()) {
            return body.call();
        }
        return await(submit(body), timeout);
    }

    public void runVoid(ThrowingRunnable body) throws Exception {
        run(() -> {
            body.run();
            return null;
        });
    }

    /** Submits without waiting. */
    public <T> Future<T> submit(Callable<T> body) {
        if (closed) {
            throw new IllegalStateException("browser worker is closed");
        }
        CrawlerScope scope = CrawlerScope.currentOrNull();
        StorageTransaction tx = StorageTransactions.currentIncludingClosed().orElse(null);
        busy.incrementAndGet();
        return executor.submit(() -> {
            try {
                Callable<T> bound = tx == null ? body : () -> StorageTransactions.runIn(tx, body);
                return scope == null ? bound.call() : scope.run(bound);
            } finally {
                busy.decrementAndGet();
            }
        });
    }

    private static <T> T await(Future<T> future, Duration timeout) throws Exception {
        try {
            return timeout == null ? future.get() : future.get(Math.max(1, timeout.toNanos()), TimeUnit.NANOSECONDS);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception ex) {
                throw ex;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw e;
        } catch (TimeoutException e) {
            throw new net.taptech.jcrawler.errors.RequestTimeoutException("Browser operation timed out after " + timeout.toMillis() + " ms", e);
        }
    }

    @Override
    public void close() {
        closed = true;
        executor.shutdown();
    }

    /** Stops accepting work and interrupts the running task (used only when killing a hung browser). */
    public void closeNow() {
        closed = true;
        executor.shutdownNow();
    }

    @FunctionalInterface
    public interface ThrowingRunnable {
        void run() throws Exception;
    }
}
