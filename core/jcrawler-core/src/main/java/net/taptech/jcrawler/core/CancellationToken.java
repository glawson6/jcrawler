package net.taptech.jcrawler.core;

import net.taptech.jcrawler.errors.CancelledException;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Cooperative cancellation signal. Set when a time budget expires or the crawler shuts down; checked at
 * every framework entry point a handler is likely to call. The port of Crawlee's {@code tryCancel()}.
 */
public final class CancellationToken {

    private static final CancellationToken NONE = new CancellationToken(true);

    private final boolean inert;
    private final Object lock = new Object();
    private volatile String reason;
    private final List<Runnable> listeners = new ArrayList<>();

    private CancellationToken(boolean inert) {
        this.inert = inert;
    }

    public static CancellationToken create() {
        return new CancellationToken(false);
    }

    /** A token that can never be cancelled. */
    public static CancellationToken none() {
        return NONE;
    }

    public boolean isCancelled() {
        return reason != null;
    }

    public Optional<String> reason() {
        return Optional.ofNullable(reason);
    }

    /** Cancels the token (idempotent) and runs the registered listeners once. */
    public void cancel(String why) {
        if (inert) {
            return;
        }
        List<Runnable> toRun;
        synchronized (lock) {
            if (reason != null) {
                return;
            }
            reason = why == null ? "cancelled" : why;
            toRun = new ArrayList<>(listeners);
            listeners.clear();
        }
        for (Runnable r : toRun) {
            try {
                r.run();
            } catch (RuntimeException ignored) {
                // listeners must not break cancellation
            }
        }
    }

    /** Registers a listener; runs immediately when already cancelled. */
    public void onCancel(Runnable listener) {
        if (inert) {
            return;
        }
        boolean runNow;
        synchronized (lock) {
            runNow = reason != null;
            if (!runNow) {
                listeners.add(listener);
            }
        }
        if (runNow) {
            listener.run();
        }
    }

    /** Throws {@link CancelledException} when cancelled. */
    public void checkpoint() {
        String r = reason;
        if (r != null) {
            throw new CancelledException(r);
        }
    }
}
