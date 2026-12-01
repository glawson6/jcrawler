package net.taptech.jcrawler.basic.crawler;

import java.util.Optional;

/** Receives requests the crawler decided not to process. */
@FunctionalInterface
public interface SkippedRequestCallback {

    record SkippedRequest(String url, SkippedRequestReason reason, Optional<String> message) {
    }

    void onSkipped(SkippedRequest skipped) throws Exception;
}
