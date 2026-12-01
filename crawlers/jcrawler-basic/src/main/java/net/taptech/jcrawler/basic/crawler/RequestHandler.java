package net.taptech.jcrawler.basic.crawler;

/** User code invoked once per request. */
@FunctionalInterface
public interface RequestHandler<C extends CrawlingContext> {
    void handle(C context) throws Exception;
}
