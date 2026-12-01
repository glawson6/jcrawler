package net.taptech.jcrawler.basic.autoscaling;

import java.time.Instant;

/**
 * A resource's overload state at a point in time.
 *
 * <p>Ported from packages/basic-crawler/src/internals/autoscaling/load-signal.ts.
 */
public interface LoadSnapshot {

    Instant createdAt();

    boolean isOverloaded();

    record Simple(Instant createdAt, boolean isOverloaded) implements LoadSnapshot {
    }

    static LoadSnapshot of(Instant createdAt, boolean overloaded) {
        return new Simple(createdAt, overloaded);
    }
}
