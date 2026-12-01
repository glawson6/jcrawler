package net.taptech.jcrawler.errors;

/**
 * Thrown when a scope-level service is replaced after it has already been resolved.
 *
 * <p>Ported from packages/core/src/errors.ts ({@code ServiceConflictError}).
 */
public class ServiceConflictException extends JCrawlerException {

    public ServiceConflictException(String message) {
        super(message);
    }
}
