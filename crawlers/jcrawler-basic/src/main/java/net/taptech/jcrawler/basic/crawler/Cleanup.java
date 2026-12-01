package net.taptech.jcrawler.basic.crawler;

import java.util.Optional;

/** A deferred cleanup; receives the failure that ended the request, if any. */
@FunctionalInterface
public interface Cleanup {
    void run(Optional<Throwable> error) throws Exception;
}
