package net.taptech.jcrawler.playwright.adaptive;

import net.taptech.jcrawler.basic.crawler.CrawlingContext;
import net.taptech.jcrawler.basic.errors.ContextPipelineCleanupException;
import net.taptech.jcrawler.basic.pipeline.ContextConsumer;
import net.taptech.jcrawler.basic.pipeline.ContextPipeline;
import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.storage.DefaultStorageTransaction;
import net.taptech.jcrawler.storage.StorageTransaction;
import net.taptech.jcrawler.storage.StorageTransactions;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;

/**
 * One run of the request handler through an inner pipeline inside its own storage transaction. When the attempt
 * fails, the inner pipeline's cleanups (which close the page) are held until {@link #release()} so error handlers
 * can still inspect the inner context.
 *
 * <p>Ported from adaptive-playwright-crawler.ts ({@code Attempt}).
 */
final class Attempt {

    private final DefaultStorageTransaction transaction;
    private final CrawlerScope scope;
    private final CountDownLatch cleanupsReleased = new CountDownLatch(1);
    private final CompletableFuture<Void> failure = new CompletableFuture<>();
    private final AtomicReference<Throwable> error = new AtomicReference<>();
    private volatile boolean failed;
    private volatile boolean heldBeforeCleanups;
    private volatile boolean releaseDeferred;
    private volatile Future<?> call;
    private volatile CrawlingContext innerContext;

    Attempt(DefaultStorageTransaction transaction, CrawlerScope scope) {
        this.transaction = transaction;
        this.scope = scope;
    }

    DefaultStorageTransaction transaction() {
        return transaction;
    }

    boolean failed() {
        return failed;
    }

    Optional<Throwable> error() {
        return Optional.ofNullable(error.get());
    }

    Optional<CrawlingContext> innerContext() {
        return Optional.ofNullable(innerContext);
    }

    void captureInnerContext(CrawlingContext ctx) {
        innerContext = ctx;
    }

    /**
     * Runs the pipeline with the consumer on a separate virtual thread (inside this attempt's transaction) and
     * returns when it completes, or as soon as it fails (its cleanups then wait for {@link #release()}).
     */
    void run(ContextPipeline<CrawlingContext, ?> pipeline, CrawlingContext base, ContextConsumer<CrawlingContext> consumer) throws Exception {
        @SuppressWarnings("unchecked")
        ContextPipeline<CrawlingContext, CrawlingContext> typed = (ContextPipeline<CrawlingContext, CrawlingContext>) pipeline;
        CompletableFuture<Void> done = new CompletableFuture<>();
        call = scope.virtualExecutor().submit(() -> {
            try {
                StorageTransactions.runIn(transaction, () -> {
                    typed.call(base, consumer, err -> {
                        heldBeforeCleanups = true;
                        fail(err);
                        try {
                            cleanupsReleased.await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    });
                    return null;
                });
                done.complete(null);
            } catch (Throwable t) {
                done.completeExceptionally(t);
            }
        });
        CompletableFuture.anyOf(done, failure).handle((r, t) -> null).join();
        if (failed) {
            throw asException(error.get());
        }
        if (done.isCompletedExceptionally()) {
            try {
                done.join();
            } catch (java.util.concurrent.CompletionException e) {
                throw asException(e.getCause());
            }
        }
    }

    void fail(Throwable reason) {
        if (error.compareAndSet(null, reason)) {
            failed = true;
            failure.completeExceptionally(reason);
        }
    }

    /** Lets the held cleanups run and waits for them. */
    void release() {
        cleanupsReleased.countDown();
        Future<?> c = call;
        if (heldBeforeCleanups && c != null) {
            try {
                c.get();
            } catch (ExecutionException e) {
                if (e.getCause() instanceof ContextPipelineCleanupException cleanupError) {
                    throw cleanupError;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Defers the release to the outer request's cleanups so error handlers see the inner context. */
    void exposeToErrorHandlers(CrawlingContext outer) {
        releaseDeferred = true;
        outer.registerDeferredCleanup(ignored -> release());
    }

    void settle() {
        try {
            if (!releaseDeferred) {
                release();
            }
        } finally {
            if (transaction.state() == StorageTransaction.State.OPEN) {
                transaction.rollback();
            }
            transaction.dispose();
        }
    }

    private static Exception asException(Throwable t) {
        if (t instanceof Exception e) {
            return e;
        }
        if (t instanceof Error err) {
            throw err;
        }
        return new RuntimeException(t);
    }
}
