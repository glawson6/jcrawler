package net.taptech.jcrawler.core;

import java.time.Duration;
import java.util.function.LongSupplier;

/**
 * A mutable, extendable deadline. Every framework I/O call bounds itself with {@link #remaining()}; this
 * is the port of Crawlee's {@code @apify/timeout} nested windows without thread interrupts.
 */
public final class TimeBudget {

    private static final long UNBOUNDED = Long.MAX_VALUE;

    private final LongSupplier nanoTime;
    private final Object lock = new Object();
    private long deadlineNanos;

    private TimeBudget(LongSupplier nanoTime, long deadlineNanos) {
        this.nanoTime = nanoTime;
        this.deadlineNanos = deadlineNanos;
    }

    public static TimeBudget of(Duration duration) {
        return of(duration, System::nanoTime);
    }

    public static TimeBudget of(Duration duration, LongSupplier nanoTime) {
        if (duration == null || duration.isNegative()) {
            throw new IllegalArgumentException("duration must be non-negative");
        }
        return new TimeBudget(nanoTime, nanoTime.getAsLong() + duration.toNanos());
    }

    public static TimeBudget unbounded() {
        return new TimeBudget(System::nanoTime, UNBOUNDED);
    }

    public boolean isUnbounded() {
        synchronized (lock) {
            return deadlineNanos == UNBOUNDED;
        }
    }

    /** Remaining time; {@link Duration#ZERO} once expired; a very large value when unbounded. */
    public Duration remaining() {
        synchronized (lock) {
            if (deadlineNanos == UNBOUNDED) {
                return Duration.ofDays(365L * 100);
            }
            long left = deadlineNanos - nanoTime.getAsLong();
            return left <= 0 ? Duration.ZERO : Duration.ofNanos(left);
        }
    }

    /** Remaining time, or {@code fallback} when this budget is unbounded. */
    public Duration remainingOr(Duration fallback) {
        return isUnbounded() ? fallback : remaining();
    }

    public boolean expired() {
        synchronized (lock) {
            return deadlineNanos != UNBOUNDED && nanoTime.getAsLong() >= deadlineNanos;
        }
    }

    /** Pushes the deadline out by {@code extra}. Crawlee's {@code extendTimeout()}. */
    public void extend(Duration extra) {
        if (extra == null || extra.isNegative()) {
            throw new IllegalArgumentException("extra must be non-negative");
        }
        synchronized (lock) {
            if (deadlineNanos != UNBOUNDED) {
                deadlineNanos += extra.toNanos();
            }
        }
    }

    /** Smallest of this budget and {@code other}, as a new budget sharing the same clock. */
    public TimeBudget min(TimeBudget other) {
        synchronized (lock) {
            long otherDeadline;
            synchronized (other.lock) {
                otherDeadline = other.deadlineNanos;
            }
            return new TimeBudget(nanoTime, Math.min(deadlineNanos, otherDeadline));
        }
    }

    @Override
    public String toString() {
        return isUnbounded() ? "TimeBudget[unbounded]" : "TimeBudget[remaining=" + remaining().toMillis() + "ms]";
    }
}
