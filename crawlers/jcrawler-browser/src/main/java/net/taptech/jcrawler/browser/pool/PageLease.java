package net.taptech.jcrawler.browser.pool;

import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A page handed out by the pool together with the worker thread it must be used on. {@link #run} executes on
 * that thread (inline when already there); {@link #close} returns the page to the pool.
 */
public final class PageLease<P> {

    private final String id;
    private final P page;
    private final BrowserController<?, P, ?, ?> controller;
    private final BrowserPool<P> pool;
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile boolean cancelled;

    PageLease(String id, P page, BrowserController<?, P, ?, ?> controller, BrowserPool<P> pool) {
        this.id = id;
        this.page = page;
        this.controller = controller;
        this.pool = pool;
    }

    public String id() { return id; }
    public P page() { return page; }
    public BrowserController<?, P, ?, ?> controller() { return controller; }
    public BrowserWorker worker() { return controller.worker(); }
    public boolean isClosed() { return closed.get(); }
    public boolean isCancelled() { return cancelled; }

    /** Marks the lease as abandoned (the request timed out); the page is closed as soon as the worker is free. */
    public void cancel() {
        cancelled = true;
    }

    public <T> T run(Callable<T> body) throws Exception {
        return controller.worker().run(body);
    }

    public void runVoid(BrowserWorker.ThrowingRunnable body) throws Exception {
        controller.worker().runVoid(body);
    }

    /** Closes the page; {@code error} tells the pool why (a session error retires the browser). */
    public void close(Optional<Throwable> error) {
        if (closed.compareAndSet(false, true)) {
            pool.closePage(this, error);
        }
    }

    boolean markClosed() {
        return closed.compareAndSet(false, true);
    }
}
