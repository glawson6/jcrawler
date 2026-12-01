package net.taptech.jcrawler.request;

import java.time.Duration;
import java.util.Optional;

/**
 * A hint to a {@link RequestManager} that a domain should be slowed down.
 *
 * <p>Ported from packages/core/src/storages/request-manager.ts ({@code PacingSignal}).
 */
public sealed interface PacingSignal {

    record RateLimited(String url, Optional<Duration> retryAfter, Optional<PacingScope> scope) implements PacingSignal {
    }

    record MinInterval(String url, Duration interval, PacingScope scope) implements PacingSignal {
    }

    record MinIntervalEverywhere(Duration interval, PacingScope scope) implements PacingSignal {
    }
}
