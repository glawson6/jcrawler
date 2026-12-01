package net.taptech.jcrawler.basic.crawler;

import net.taptech.jcrawler.core.CancellationToken;
import net.taptech.jcrawler.core.TimeBudget;

import java.time.Duration;
import java.util.Optional;

/**
 * The time budgets of one request: the internal (whole-request) budget, the handler budget, and the shared
 * navigation window that HTTP/browser crawlers create lazily. {@link #extendAll} is what {@code ctx.extendTimeout}
 * calls.
 */
public final class RequestTimeouts {

    private final TimeBudget internal;
    private final TimeBudget handler;
    private final CancellationToken cancel;
    private volatile TimeBudget navigation;
    private volatile boolean timedOut;

    public RequestTimeouts(Duration internal, Duration handler) {
        this.internal = TimeBudget.of(internal);
        this.handler = TimeBudget.of(handler);
        this.cancel = CancellationToken.create();
    }

    public TimeBudget internal() {
        return internal;
    }

    public TimeBudget handler() {
        return handler;
    }

    public CancellationToken cancel() {
        return cancel;
    }

    public Optional<TimeBudget> navigation() {
        return Optional.ofNullable(navigation);
    }

    /** Creates (or returns) the shared navigation window. */
    public TimeBudget navigation(Duration window) {
        TimeBudget n = navigation;
        if (n == null) {
            n = TimeBudget.of(window);
            navigation = n;
        }
        return n;
    }

    public void extendAll(Duration extra) {
        internal.extend(extra);
        handler.extend(extra);
        TimeBudget n = navigation;
        if (n != null) {
            n.extend(extra);
        }
    }

    public boolean timedOut() {
        return timedOut;
    }

    public void markTimedOut() {
        timedOut = true;
    }
}
