package net.taptech.jcrawler.request;

import java.time.Instant;
import java.util.Optional;

/**
 * Whether a request source can hand out a request right now.
 *
 * <p>Ported from packages/core/src/storages/request-loader.ts ({@code RequestSourceStatus}).
 */
public sealed interface Readiness {

    record Ready() implements Readiness {
    }

    record Waiting(Optional<Instant> readyAt) implements Readiness {
    }

    record Stalled(String reason) implements Readiness {
    }

    record Finished() implements Readiness {
    }

    Readiness READY = new Ready();
    Readiness FINISHED = new Finished();

    static Readiness waiting() {
        return new Waiting(Optional.empty());
    }

    static Readiness waiting(Instant readyAt) {
        return new Waiting(Optional.ofNullable(readyAt));
    }

    static Readiness stalled(String reason) {
        return new Stalled(reason);
    }

    /** Ready beats Waiting (earliest readyAt wins) beats Stalled beats Finished. */
    static Readiness join(Readiness a, Readiness b) {
        if (a instanceof Ready || b instanceof Ready) {
            return READY;
        }
        if (a instanceof Waiting wa && b instanceof Waiting wb) {
            Instant ra = wa.readyAt().orElse(null);
            Instant rb = wb.readyAt().orElse(null);
            if (ra == null) {
                return rb == null ? wa : wa; // undefined readyAt means "as soon as possible"
            }
            if (rb == null) {
                return wb;
            }
            return ra.isBefore(rb) ? wa : wb;
        }
        if (a instanceof Waiting) {
            return a;
        }
        if (b instanceof Waiting) {
            return b;
        }
        if (a instanceof Stalled) {
            return a;
        }
        if (b instanceof Stalled) {
            return b;
        }
        return FINISHED;
    }
}
