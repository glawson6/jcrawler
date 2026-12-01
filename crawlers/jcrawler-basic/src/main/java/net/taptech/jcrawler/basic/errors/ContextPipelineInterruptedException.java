package net.taptech.jcrawler.basic.errors;

import net.taptech.jcrawler.basic.crawler.SkippedRequestReason;
import net.taptech.jcrawler.errors.JCrawlerException;

import java.util.Optional;

/**
 * Settles the request as skipped: no retry, no failure, storage writes rolled back. Thrown by
 * {@code CrawlingContext.skipRequest()} and by pipeline filters.
 *
 * <p>Ported from packages/basic-crawler/src/internals/errors.ts ({@code ContextPipelineInterruptedError}).
 */
public class ContextPipelineInterruptedException extends JCrawlerException {

    private final SkippedRequestReason reason;
    private final Optional<String> skipMessage;

    public ContextPipelineInterruptedException(SkippedRequestReason reason, String skipMessage) {
        super(skipMessage == null ? "Request was skipped" : skipMessage);
        this.reason = reason;
        this.skipMessage = Optional.ofNullable(skipMessage);
    }

    public SkippedRequestReason reason() {
        return reason;
    }

    public Optional<String> skipMessage() {
        return skipMessage;
    }
}
