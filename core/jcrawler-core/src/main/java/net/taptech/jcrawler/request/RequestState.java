package net.taptech.jcrawler.request;

/**
 * Lifecycle state of a request while being processed. Ordinal equals Crawlee's numeric value.
 *
 * <p>Ported from packages/basic-crawler/src/internals/crawling-request.ts ({@code RequestState}).
 */
public enum RequestState {
    UNPROCESSED, BEFORE_NAV, AFTER_NAV, REQUEST_HANDLER, DONE, ERROR_HANDLER, ERROR, SKIPPED
}
