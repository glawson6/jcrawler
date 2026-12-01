package net.taptech.jcrawler.basic.pipeline;

/**
 * One pipeline step: receives the context built so far and returns the next, richer context (usually wrapping
 * the input). Teardown goes through {@code onCleanup}.
 *
 * <p>Ported from packages/basic-crawler/src/internals/crawlers/context-pipeline.ts ({@code ContextMiddleware}).
 */
@FunctionalInterface
public interface ContextMiddleware<I, O> {
    O apply(I context, CleanupRegistrar onCleanup) throws Exception;
}
