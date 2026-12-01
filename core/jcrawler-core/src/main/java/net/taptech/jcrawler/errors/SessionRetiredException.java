package net.taptech.jcrawler.errors;

/**
 * Signals that the session was retired while the request was in flight.
 *
 * <p>Ported from packages/core/src/errors.ts ({@code SessionRetiredError}).
 */
public class SessionRetiredException extends JCrawlerException {

    public SessionRetiredException() {
        super("Session was retired");
    }

    public SessionRetiredException(String message) {
        super(message);
    }
}
