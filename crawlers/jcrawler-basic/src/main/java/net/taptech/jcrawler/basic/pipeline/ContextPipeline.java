package net.taptech.jcrawler.basic.pipeline;

import net.taptech.jcrawler.basic.crawler.Cleanup;
import net.taptech.jcrawler.basic.errors.ContextPipelineCleanupException;
import net.taptech.jcrawler.basic.errors.ContextPipelineInitializationException;
import net.taptech.jcrawler.basic.errors.RequestHandlerException;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Builds the crawling context step by step through a chain of middlewares, hands the final context to a
 * consumer, and runs registered cleanups in reverse order even when something failed.
 *
 * <p>In Java each middleware returns the next context object instead of merging properties, so the chain is
 * typed as {@code B -> ... -> C}.
 *
 * <p>Ported from packages/basic-crawler/src/internals/crawlers/context-pipeline.ts.
 */
public final class ContextPipeline<B, C> {

    private final List<ContextMiddleware<Object, Object>> middlewares;

    private ContextPipeline(List<ContextMiddleware<Object, Object>> middlewares) {
        this.middlewares = middlewares;
    }

    public static <B> ContextPipeline<B, B> create() {
        return new ContextPipeline<>(List.of());
    }

    @SuppressWarnings("unchecked")
    public <N> ContextPipeline<B, N> compose(ContextMiddleware<? super C, ? extends N> middleware) {
        List<ContextMiddleware<Object, Object>> next = new ArrayList<>(middlewares);
        next.add((ContextMiddleware<Object, Object>) middleware);
        return new ContextPipeline<>(next);
    }

    /** Appends another pipeline whose base context is this pipeline's output. */
    public <F> ContextPipeline<B, F> chain(ContextPipeline<C, F> other) {
        List<ContextMiddleware<Object, Object>> next = new ArrayList<>(middlewares);
        next.addAll(other.middlewares);
        return new ContextPipeline<>(next);
    }

    public int size() {
        return middlewares.size();
    }

    /**
     * Runs the chain and the consumer. A middleware failure is passed to {@code onError} as a
     * {@link ContextPipelineInitializationException}, a consumer failure as a {@link RequestHandlerException}
     * (original in {@code cause}); the rest of the chain and the consumer are skipped after a middleware failure.
     * Cleanups run afterwards in reverse order with the same failure; a cleanup that throws fails the call with a
     * {@link ContextPipelineCleanupException}. Whatever {@code onError} throws propagates.
     */
    @SuppressWarnings("unchecked")
    public void call(B base, ContextConsumer<? super C> consumer, Consumer<Throwable> onError) {
        List<Cleanup> cleanups = new ArrayList<>();
        CleanupRegistrar registrar = cleanups::add;
        Throwable failure = null;
        boolean consumerStarted = false;
        try {
            Object ctx = base;
            for (ContextMiddleware<Object, Object> middleware : middlewares) {
                ctx = middleware.apply(ctx, registrar);
            }
            consumerStarted = true;
            consumer.accept((C) ctx);
        } catch (Throwable t) {
            failure = consumerStarted ? new RequestHandlerException(t) : new ContextPipelineInitializationException(t);
            onError.accept(failure);
        } finally {
            Optional<Throwable> error = Optional.ofNullable(failure);
            for (int i = cleanups.size() - 1; i >= 0; i--) {
                try {
                    cleanups.get(i).run(error);
                } catch (Throwable t) {
                    throw new ContextPipelineCleanupException(t);
                }
            }
        }
    }
}
