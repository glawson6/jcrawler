package net.taptech.jcrawler.basic.errors;

import net.taptech.jcrawler.errors.JCrawlerException;

/** {@code AutoscaledPool.pause(timeout)} ran out of time waiting for in-flight tasks. */
public class PoolPauseTimeoutException extends JCrawlerException {
    public PoolPauseTimeoutException(String message) {
        super(message);
    }
}
