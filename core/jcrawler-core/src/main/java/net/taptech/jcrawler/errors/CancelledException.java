package net.taptech.jcrawler.errors;

/**
 * Thrown by {@link net.taptech.jcrawler.core.CancellationToken#checkpoint()} once the task was cancelled
 * (timeout or crawler shutdown). The Java port of Crawlee's {@code tryCancel()}.
 */
public class CancelledException extends JCrawlerException {

    public CancelledException(String message) {
        super(message);
    }
}
