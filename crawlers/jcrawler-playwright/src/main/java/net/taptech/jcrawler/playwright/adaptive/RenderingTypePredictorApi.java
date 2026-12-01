package net.taptech.jcrawler.playwright.adaptive;

import net.taptech.jcrawler.request.Request;

import java.util.List;

/** Predicts whether a request's page can be crawled statically; learns from detection results. */
public interface RenderingTypePredictorApi {

    RenderingTypePrediction predict(Request request);

    void storeResult(List<Request> requests, RenderingType renderingType);

    default void storeResult(Request request, RenderingType renderingType) {
        storeResult(List.of(request), renderingType);
    }

    default void initialize() {
    }

    default void teardown() {
    }
}
