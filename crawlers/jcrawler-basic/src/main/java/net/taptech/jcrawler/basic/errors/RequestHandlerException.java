package net.taptech.jcrawler.basic.errors;

import net.taptech.jcrawler.errors.JCrawlerException;

/** Wraps a request handler failure, telling it apart from a middleware failure. Ported from packages/basic-crawler/src/internals/errors.ts. */
public class RequestHandlerException extends JCrawlerException {
    public RequestHandlerException(Throwable cause) {
        super(cause == null ? "Request handler failed" : cause.toString(), cause);
    }
}
