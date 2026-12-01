package net.taptech.jcrawler.playwright.adaptive;

import net.taptech.jcrawler.request.Request;

/** Compares the HTTP-only and browser results of a detection run. */
@FunctionalInterface
public interface ResultComparator {
    ResultComparison compare(AttemptResultView http, AttemptResultView browser, Request request);

    /** Crawlee's {@code fullResultComparator}: dataset items, enqueued URLs and key-value changes must all match. */
    static ResultComparator full() {
        return (a, b, r) -> ResultComparison.of(a.datasetItems().equals(b.datasetItems()) && a.enqueuedUrls().equals(b.enqueuedUrls())
                && a.keyValueStoreChanges().equals(b.keyValueStoreChanges()));
    }

    /** The default: dataset items must be deeply equal. */
    static ResultComparator datasetItems() {
        return (a, b, r) -> ResultComparison.of(a.datasetItems().equals(b.datasetItems()));
    }
}
