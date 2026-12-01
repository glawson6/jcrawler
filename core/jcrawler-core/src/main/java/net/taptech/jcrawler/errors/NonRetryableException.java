package net.taptech.jcrawler.errors;

/**
 * Errors of this type are never retried: the request is marked as failed immediately.
 *
 * <p>Ported from packages/core/src/errors.ts ({@code NonRetryableError}).
 */
public class NonRetryableException extends JCrawlerException {

    public NonRetryableException(String message) {
        super(message);
    }

    public NonRetryableException(String message, Throwable cause) {
        super(message, cause);
    }
}
