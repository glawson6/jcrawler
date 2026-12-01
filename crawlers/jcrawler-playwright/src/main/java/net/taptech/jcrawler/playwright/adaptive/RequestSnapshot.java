package net.taptech.jcrawler.playwright.adaptive;

import net.taptech.jcrawler.core.Json;
import net.taptech.jcrawler.request.Request;
import net.taptech.jcrawler.request.RequestState;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A deep copy of the mutable parts of a {@link Request}, so an attempt's changes can be reverted (Crawlee tracks
 * the request through a Proxy and a {@code MutationJournal}; a snapshot is the Java equivalent).
 */
final class RequestSnapshot {

    private final String url;
    private final String loadedUrl;
    private final boolean noRetry;
    private final int retryCount;
    private final Integer maxRetries;
    private final boolean skipNavigation;
    private final RequestState state;
    private final Map<String, String> headers;
    private final Map<String, Object> userData;

    private RequestSnapshot(Request r) {
        url = r.url();
        loadedUrl = r.loadedUrl().orElse(null);
        noRetry = r.noRetry();
        retryCount = r.retryCount();
        maxRetries = r.maxRetries().isPresent() ? r.maxRetries().getAsInt() : null;
        skipNavigation = r.skipNavigation();
        state = r.state();
        headers = new LinkedHashMap<>(r.headers());
        userData = deepCopy(r.userData());
    }

    static RequestSnapshot of(Request r) {
        return new RequestSnapshot(r);
    }

    /** Restores every tracked field of {@code r} to the snapshot. */
    void restoreOnto(Request r) {
        r.setUrl(url);
        r.setLoadedUrl(loadedUrl);
        r.setNoRetry(noRetry);
        r.setRetryCount(retryCount);
        r.setMaxRetries(maxRetries);
        r.setSkipNavigation(skipNavigation);
        r.setState(state);
        r.headers().clear();
        r.headers().putAll(headers);
        r.setUserData(deepCopy(userData));
    }

    /** A detached copy of the request as it was at snapshot time. */
    Request toRequest(Request original) {
        Request copy = Request.fromStored(original.toStored());
        restoreOnto(copy);
        return copy;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> deepCopy(Map<String, Object> map) {
        return (Map<String, Object>) Json.parse(Json.stringify(map), Map.class);
    }
}
