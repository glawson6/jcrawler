package net.taptech.jcrawler.observability;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import net.taptech.jcrawler.basic.crawler.BasicCrawler;
import net.taptech.jcrawler.basic.instrumentation.CrawlerInstrumentation;
import net.taptech.jcrawler.request.Request;

/**
 * Emits one Micrometer {@link Observation} per instrumented crawler method, named and tagged as Crawlee's OpenTelemetry
 * spans: {@code crawlee.crawler.run}, {@code crawlee.crawler.handleRequest}, {@code crawlee.crawler.runRequestHandler},
 * {@code crawlee.crawler.requestFunctionErrorHandler}, {@code crawlee.crawler.handleFailedRequestHandler},
 * {@code crawlee.http.makeHttpRequest}, {@code crawlee.browser.navigate}; keys {@code crawlee.crawler},
 * {@code crawlee.request.id}, {@code url.full}, {@code http.request.method}, {@code crawlee.request.retry_count}.
 *
 * <p>Ported from packages/otel/src/internals/crawler-instrumentation.ts.
 */
public final class ObservationCrawlerInstrumentation implements CrawlerInstrumentation {

    public static final String RUN = "crawlee.crawler.run";
    public static final String HANDLE_REQUEST = "crawlee.crawler.handleRequest";
    public static final String RUN_REQUEST_HANDLER = "crawlee.crawler.runRequestHandler";
    public static final String ERROR_HANDLER = "crawlee.crawler.requestFunctionErrorHandler";
    public static final String FAILED_REQUEST_HANDLER = "crawlee.crawler.handleFailedRequestHandler";
    public static final String HTTP_REQUEST = "crawlee.http.makeHttpRequest";
    public static final String NAVIGATE = "crawlee.browser.navigate";

    private final ObservationRegistry registry;

    public ObservationCrawlerInstrumentation(ObservationRegistry registry) {
        this.registry = registry;
    }

    @Override
    public Span startRun(BasicCrawler<?> crawler) {
        Observation o = Observation.createNotStarted(RUN, registry)
                .lowCardinalityKeyValue("crawlee.crawler", crawler.getClass().getSimpleName())
                .lowCardinalityKeyValue("crawlee.crawler.id", crawler.id())
                .start();
        return new ObservationSpan(o);
    }

    @Override
    public Span startHandleRequest(Request request) {
        return requestSpan(HANDLE_REQUEST, request);
    }

    @Override
    public Span startRequestHandler(Request request) {
        return requestSpan(RUN_REQUEST_HANDLER, request);
    }

    @Override
    public Span startErrorHandler(Request request, Throwable error) {
        Observation o = requestObservation(ERROR_HANDLER, request).highCardinalityKeyValue("error.type", error.getClass().getName()).start();
        return new ObservationSpan(o);
    }

    @Override
    public Span startFailedRequestHandler(Request request, Throwable error) {
        Observation o = requestObservation(FAILED_REQUEST_HANDLER, request).highCardinalityKeyValue("error.type", error.getClass().getName()).start();
        return new ObservationSpan(o);
    }

    @Override
    public Span startHttpRequest(Request request) {
        return requestSpan(HTTP_REQUEST, request);
    }

    @Override
    public Span startNavigation(Request request) {
        return requestSpan(NAVIGATE, request);
    }

    private Span requestSpan(String name, Request request) {
        return new ObservationSpan(requestObservation(name, request).start());
    }

    private Observation requestObservation(String name, Request request) {
        return Observation.createNotStarted(name, registry)
                .highCardinalityKeyValue("crawlee.request.id", request.id().orElse(request.uniqueKey()))
                .highCardinalityKeyValue("url.full", request.url())
                .lowCardinalityKeyValue("http.request.method", request.method().name())
                .lowCardinalityKeyValue("crawlee.request.retry_count", Integer.toString(request.retryCount()));
    }

    private static final class ObservationSpan implements Span {
        private final Observation observation;
        private final Observation.Scope scope;

        ObservationSpan(Observation observation) {
            this.observation = observation;
            this.scope = observation.openScope();
        }

        @Override
        public void error(Throwable error) {
            observation.error(error);
        }

        @Override
        public void close() {
            scope.close();
            observation.stop();
        }
    }
}
