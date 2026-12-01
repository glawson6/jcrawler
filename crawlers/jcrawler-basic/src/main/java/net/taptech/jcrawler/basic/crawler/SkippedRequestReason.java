package net.taptech.jcrawler.basic.crawler;

/**
 * Why a request was skipped (reported to {@code onSkippedRequest}).
 *
 * <p>Ported from packages/basic-crawler/src/internals/crawling-request.ts ({@code SkippedRequestReason}).
 */
public enum SkippedRequestReason {
    ROBOTS_TXT("robotsTxt"),
    LIMIT("limit"),
    ENQUEUE_LIMIT("enqueueLimit"),
    FILTERS("filters"),
    TRANSFORM("transform"),
    REDIRECT("redirect"),
    DEPTH("depth"),
    MANUAL("manual");

    private final String value;

    SkippedRequestReason(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }
}
