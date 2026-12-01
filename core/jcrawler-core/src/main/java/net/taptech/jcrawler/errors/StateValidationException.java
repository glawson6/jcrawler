package net.taptech.jcrawler.errors;

/**
 * Thrown when a persisted state record does not match the expected shape.
 *
 * <p>Ported from packages/core/src/errors.ts ({@code StateValidationError}).
 */
public class StateValidationException extends JCrawlerException {

    public StateValidationException(String message) {
        super(message);
    }
}
