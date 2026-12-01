package net.taptech.jcrawler.basic.crawler;

import java.util.Optional;
import java.util.concurrent.Callable;

/** Overrides for the task loop predicates. Ported from autoscaled-pool.ts ({@code TaskLoopPredicates}). */
public record TaskLoopOptions(Optional<Callable<Boolean>> isTaskReady, Optional<Callable<Boolean>> isFinished) {

    public static TaskLoopOptions none() {
        return new TaskLoopOptions(Optional.empty(), Optional.empty());
    }
}
