package net.taptech.jcrawler.basic.crawler;

/** Invoked before a retry ({@code errorHandler}) or after the final failure ({@code failedRequestHandler}). */
@FunctionalInterface
public interface ErrorHandler<C extends CrawlingContext> {
    void handle(C context, Throwable error) throws Exception;
}
