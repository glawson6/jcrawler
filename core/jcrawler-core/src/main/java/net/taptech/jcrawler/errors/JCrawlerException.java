package net.taptech.jcrawler.errors;

/**
 * Root of the jcrawler exception hierarchy. All jcrawler exceptions are unchecked.
 */
public class JCrawlerException extends RuntimeException {

    public JCrawlerException(String message) {
        super(message);
    }

    public JCrawlerException(String message, Throwable cause) {
        super(message, cause);
    }
}
