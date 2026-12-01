package net.taptech.jcrawler.errors;

/**
 * Wraps a failure thrown by an after-commit callback once the storage transaction already committed.
 *
 * <p>Ported from packages/core/src/errors.ts ({@code AfterCommitError}).
 */
public class AfterCommitException extends NonRetryableException {

    public AfterCommitException(String message, Throwable cause) {
        super(message, cause);
    }
}
