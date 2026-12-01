package net.taptech.jcrawler.request;

import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.storage.StorageTransaction;
import net.taptech.jcrawler.storage.StorageTransactions;
import net.taptech.jcrawler.storage.StorageWritePolicy;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Drives the chunk-by-chunk half of {@code addRequestsBatched}: the first chunk is added before returning,
 * the rest continue in the background (paced by {@code waitBetweenBatches}) unless the caller waits or a
 * deferred transaction is active.
 *
 * <p>Ported from packages/core/src/storages/batched-adds.ts ({@code drainRequestBatches}).
 */
public final class BatchedAdds {

    @FunctionalInterface
    public interface ChunkProcessor {
        List<ProcessedRequest> process(List<RequestSource> chunk, boolean isInitial);
    }

    private BatchedAdds() {
    }

    public static AddRequestsBatchedResult drain(CrawlerScope scope, Iterator<? extends RequestSource> items, AddRequestsBatchedOptions options,
                                                 ChunkProcessor processChunk, Consumer<CompletableFuture<?>> trackBackgroundBatches, Logger log) {
        Optional<StorageTransaction> tx = StorageTransactions.current();
        boolean deferred = tx.isPresent() && tx.get().writePolicy().requestQueue() == StorageWritePolicy.RequestQueueWriteMode.DEFERRED;
        boolean reportsOverLimit = options.maxNewRequests().isPresent() && options.waitForAllRequestsToBeAdded();
        long[] remainingBudget = {options.maxNewRequests().orElse(Long.MAX_VALUE)};

        ChunkStep step = new ChunkStep(items, options.batchSize(), remainingBudget);
        List<RequestSource> initial = step.next();
        if (initial.isEmpty()) {
            return buildResult(List.of(), CompletableFuture.completedFuture(List.of()), reportsOverLimit, items);
        }
        List<ProcessedRequest> added = new ArrayList<>(addChunk(processChunk, initial, true, options, remainingBudget));
        if (!step.hasNext()) {
            return buildResult(added, CompletableFuture.completedFuture(List.of()), reportsOverLimit, items);
        }

        boolean awaitsRemainder = options.waitForAllRequestsToBeAdded() || deferred;
        long sleepMillis = deferred ? 0 : options.waitBetweenBatches().toMillis();
        java.util.function.Supplier<List<ProcessedRequest>> processRemaining = () -> {
            List<ProcessedRequest> out = new ArrayList<>();
            while (step.hasNext()) {
                List<RequestSource> chunk = step.next();
                if (chunk.isEmpty()) {
                    break;
                }
                out.addAll(addChunk(processChunk, chunk, false, options, remainingBudget));
                if (sleepMillis > 0) {
                    try {
                        Thread.sleep(sleepMillis);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            return out;
        };

        CompletableFuture<List<ProcessedRequest>> remainder;
        if (awaitsRemainder) {
            remainder = new CompletableFuture<>();
            try {
                List<ProcessedRequest> rest = processRemaining.get();
                remainder.complete(rest);
                added.addAll(rest);
            } catch (RuntimeException e) {
                remainder.completeExceptionally(e);
                throw e;
            }
        } else {
            remainder = CompletableFuture.supplyAsync(() -> scope.runDetached(processRemaining::get), scope.virtualExecutor());
            remainder.whenComplete((r, error) -> {
                if (error != null) {
                    log.warn("A batch of requests could not be added to the queue in the background: {}", error.toString());
                }
            });
        }
        if (trackBackgroundBatches != null) {
            trackBackgroundBatches.accept(remainder);
        }
        return buildResult(added, remainder, reportsOverLimit, items);
    }

    private static List<ProcessedRequest> addChunk(ChunkProcessor processChunk, List<RequestSource> chunk, boolean isInitial,
                                                   AddRequestsBatchedOptions options, long[] remainingBudget) {
        List<ProcessedRequest> processed = processChunk.process(chunk, isInitial);
        if (options.maxNewRequests().isPresent()) {
            long added = processed.stream().filter(p -> !p.wasAlreadyPresent()).count();
            remainingBudget[0] = Math.max(0, remainingBudget[0] - added);
        }
        return processed;
    }

    private static AddRequestsBatchedResult buildResult(List<ProcessedRequest> added, CompletableFuture<List<ProcessedRequest>> waitForAll,
                                                        boolean reportsOverLimit, Iterator<? extends RequestSource> items) {
        if (!reportsOverLimit) {
            return new AddRequestsBatchedResult(added, waitForAll, Optional.empty());
        }
        List<RequestSource> over = new ArrayList<>();
        while (items.hasNext()) {
            over.add(items.next());
        }
        return new AddRequestsBatchedResult(added, waitForAll, Optional.of(over));
    }

    /** Lazily pulls chunks of at most {@code min(batchSize, remainingBudget)} items. */
    private static final class ChunkStep {
        private final Iterator<? extends RequestSource> items;
        private final int batchSize;
        private final long[] budget;

        ChunkStep(Iterator<? extends RequestSource> items, int batchSize, long[] budget) {
            this.items = items;
            this.batchSize = batchSize;
            this.budget = budget;
        }

        boolean hasNext() {
            return budget[0] > 0 && items.hasNext();
        }

        List<RequestSource> next() {
            int size = (int) Math.min(batchSize, budget[0]);
            List<RequestSource> chunk = new ArrayList<>(Math.max(0, Math.min(size, 1024)));
            while (chunk.size() < size && items.hasNext()) {
                chunk.add(items.next());
            }
            return chunk;
        }
    }
}
