package net.taptech.jcrawler.basic.autoscaling;

/**
 * The contract between an {@link AutoscaledPool} and its concurrency governor. {@link ConcurrencySystem} is the
 * canonical implementation. All methods are thread-safe.
 *
 * <p>Ported from packages/basic-crawler/src/internals/autoscaling/concurrency-system.ts ({@code IConcurrencySystem}).
 */
public interface ConcurrencyGovernor {

    /** Always at least 1. */
    int desiredConcurrency();

    int currentConcurrency();

    boolean isRunning();

    /** Cheap pre-check; must be true whenever the consumer has nothing in flight. */
    boolean hasCapacityForTask(ConcurrencyConsumer consumer);

    /** Atomic check-and-book (also enforces per-minute caps). */
    boolean tryRegisterTaskStart(ConcurrencyConsumer consumer, String taskId);

    void registerTaskEnd(ConcurrencyConsumer consumer, String taskId);
}
