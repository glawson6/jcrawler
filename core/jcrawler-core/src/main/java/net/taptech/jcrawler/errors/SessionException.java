package net.taptech.jcrawler.errors;

/**
 * Signals that the current session is blocked or otherwise unusable; the crawler retires it and retries
 * the request with a new session.
 *
 * <p>Ported from packages/core/src/errors.ts ({@code SessionError}).
 */
public class SessionException extends JCrawlerException {

    public SessionException() {
        this("Detected a session error, rotating session...");
    }

    public SessionException(String message) {
        super(message);
    }

    public SessionException(String message, Throwable cause) {
        super(message, cause);
    }
}
