package net.taptech.jcrawler.basic.autoscaling;

/** Identifies who asks a governor for capacity (one pool / crawler). Ported from concurrency-system.ts. */
public record ConcurrencyConsumer(String id) {
    public ConcurrencyConsumer {
        if (id == null || id.isEmpty()) {
            throw new IllegalArgumentException("Expected a non-empty consumer id");
        }
    }
}
