package net.taptech.jcrawler.basic.pipeline;

/** The final consumer of a built context (the request handler invocation). */
@FunctionalInterface
public interface ContextConsumer<C> {
    void accept(C context) throws Exception;
}
