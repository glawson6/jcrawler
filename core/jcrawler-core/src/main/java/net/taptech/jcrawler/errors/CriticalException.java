package net.taptech.jcrawler.errors;

/**
 * Errors of this type abort the whole crawler run.
 *
 * <p>Ported from packages/core/src/errors.ts ({@code CriticalError}).
 */
public class CriticalException extends NonRetryableException {

    public CriticalException(String message) {
        super(message);
    }

    public CriticalException(String message, Throwable cause) {
        super(message, cause);
    }
}
