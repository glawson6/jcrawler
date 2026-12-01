package net.taptech.jcrawler.basic.pipeline;

import net.taptech.jcrawler.basic.crawler.Cleanup;

/** Lets a middleware register teardown that runs after the final consumer, in reverse order. */
@FunctionalInterface
public interface CleanupRegistrar {
    void register(Cleanup cleanup);
}
