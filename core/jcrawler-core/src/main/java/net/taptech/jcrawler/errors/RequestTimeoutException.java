package net.taptech.jcrawler.errors;

/**
 * A request-scoped time budget (navigation, handler or internal) expired. Retryable.
 */
public class RequestTimeoutException extends JCrawlerException {

    public RequestTimeoutException(String message) {
        super(message);
    }

    public RequestTimeoutException(String message, Throwable cause) {
        super(message, cause);
    }
}
