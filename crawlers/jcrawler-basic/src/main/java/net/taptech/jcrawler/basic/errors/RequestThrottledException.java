package net.taptech.jcrawler.basic.errors;

/**
 * The domain rate-limited us: the request is reclaimed without counting a retry or penalising the session.
 *
 * <p>Ported from packages/basic-crawler/src/internals/errors.ts ({@code RequestThrottledError}).
 */
public class RequestThrottledException extends RetryRequestException {
    public RequestThrottledException() {
        this("Request is being retried later because its domain is rate-limiting us");
    }

    public RequestThrottledException(String message) {
        super(message);
    }
}
