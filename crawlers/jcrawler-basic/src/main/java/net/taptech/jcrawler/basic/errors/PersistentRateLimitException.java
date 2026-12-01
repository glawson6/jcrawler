package net.taptech.jcrawler.basic.errors;

import net.taptech.jcrawler.errors.CriticalException;

/** A domain has rate-limited us for so long the crawl is abandoned. Ported from packages/basic-crawler/src/internals/errors.ts. */
public class PersistentRateLimitException extends CriticalException {
    public PersistentRateLimitException(String message) {
        super(message);
    }
}
