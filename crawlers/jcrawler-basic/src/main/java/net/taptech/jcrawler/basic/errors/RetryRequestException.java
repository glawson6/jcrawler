package net.taptech.jcrawler.basic.errors;

import net.taptech.jcrawler.errors.JCrawlerException;

/**
 * Always retried, regardless of {@code maxRequestRetries}.
 *
 * <p>Ported from packages/basic-crawler/src/internals/errors.ts ({@code RetryRequestError}).
 */
public class RetryRequestException extends JCrawlerException {
    public RetryRequestException() {
        this("Request is being retried at the user's request");
    }

    public RetryRequestException(String message) {
        super(message);
    }
}
