package net.taptech.jcrawler.basic.instrumentation;

import net.taptech.jcrawler.basic.crawler.BasicCrawler;
import net.taptech.jcrawler.request.Request;

/**
 * Observability hooks of the crawlers. The default is a no-op; {@code jcrawler-observability} provides a Micrometer
 * Observation implementation with Crawlee's span names ({@code crawlee.crawler.run}, {@code crawlee.crawler.handleRequest},
 * {@code crawlee.crawler.runRequestHandler}, {@code crawlee.crawler.requestFunctionErrorHandler},
 * {@code crawlee.crawler.handleFailedRequestHandler}, {@code crawlee.http.makeHttpRequest}, {@code crawlee.browser.navigate}).
 *
 * <p>Ported from packages/otel (the instrumented methods and attribute names).
 */
public interface CrawlerInstrumentation {

    CrawlerInstrumentation NOOP = new CrawlerInstrumentation() {
    };

    default Span startRun(BasicCrawler<?> crawler) {
        return Span.NOOP;
    }

    default Span startHandleRequest(Request request) {
        return Span.NOOP;
    }

    default Span startRequestHandler(Request request) {
        return Span.NOOP;
    }

    default Span startErrorHandler(Request request, Throwable error) {
        return Span.NOOP;
    }

    default Span startFailedRequestHandler(Request request, Throwable error) {
        return Span.NOOP;
    }

    default Span startHttpRequest(Request request) {
        return Span.NOOP;
    }

    default Span startNavigation(Request request) {
        return Span.NOOP;
    }

    /** An open span; {@link #close()} ends it. */
    interface Span extends AutoCloseable {
        Span NOOP = new Span() {
            @Override public void error(Throwable error) { }
            @Override public void close() { }
        };

        void error(Throwable error);

        @Override
        void close();
    }
}
