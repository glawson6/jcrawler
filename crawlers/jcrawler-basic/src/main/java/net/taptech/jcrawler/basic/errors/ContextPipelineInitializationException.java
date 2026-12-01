package net.taptech.jcrawler.basic.errors;

import net.taptech.jcrawler.errors.JCrawlerException;

/** Wraps a middleware failure, telling it apart from a handler failure. Ported from packages/basic-crawler/src/internals/errors.ts. */
public class ContextPipelineInitializationException extends JCrawlerException {
    public ContextPipelineInitializationException(Throwable cause) {
        super(cause == null ? "Context pipeline initialization failed" : cause.toString(), cause);
    }
}
