package net.taptech.jcrawler.utils;

import java.time.Duration;
import java.time.Instant;

/**
 * Blocking sleep helpers.
 *
 * <p>Ported from {@code packages/utils/src/internals/general.ts} ({@code sleep}). A non-positive duration
 * returns immediately. Interruption re-sets the thread's interrupt flag and throws
 * {@link SleepInterruptedException}.
 */
public final class Sleep {

    private Sleep() {
    }

    public static void millis(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SleepInterruptedException(e);
        }
    }

    public static void duration(Duration duration) {
        if (duration == null) {
            return;
        }
        millis(duration.toMillis());
    }

    public static void until(Instant instant) {
        millis(Duration.between(Instant.now(), instant).toMillis());
    }
}
