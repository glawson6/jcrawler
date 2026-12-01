package net.taptech.jcrawler.basic.throttling;

import net.taptech.jcrawler.errors.JCrawlerException;

/** Thrown when a new domain would exceed {@code maxThrottledDomains}. Ported from throttling-request-manager.ts. */
public class ThrottledDomainLimitException extends JCrawlerException {
    public ThrottledDomainLimitException(String message) {
        super(message);
    }
}
