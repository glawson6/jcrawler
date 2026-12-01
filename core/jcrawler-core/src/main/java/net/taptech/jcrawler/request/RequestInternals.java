package net.taptech.jcrawler.request;

import net.taptech.jcrawler.utils.url.EnqueueStrategy;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * The hidden {@code userData.__crawlee} bag: per-request crawler state that is persisted with the request
 * but hidden from user code. Serialized under {@value #KEY} only when non-empty.
 *
 * <p>Ported from packages/core/src/request.ts ({@code RequestOptions.__crawlee}) and
 * packages/basic-crawler/src/internals/crawling-request.ts.
 */
public final class RequestInternals {

    public static final String KEY = "__crawlee";

    private Boolean skipNavigation;
    private Integer crawlDepth;
    private String sessionId;
    private Integer maxRetries;
    private EnqueueStrategy enqueueStrategy;
    private RequestState state;
    private String payloadEncoding;

    public Optional<Boolean> skipNavigation() { return Optional.ofNullable(skipNavigation); }
    public OptionalInt crawlDepth() { return crawlDepth == null ? OptionalInt.empty() : OptionalInt.of(crawlDepth); }
    public Optional<String> sessionId() { return Optional.ofNullable(sessionId); }
    public OptionalInt maxRetries() { return maxRetries == null ? OptionalInt.empty() : OptionalInt.of(maxRetries); }
    public Optional<EnqueueStrategy> enqueueStrategy() { return Optional.ofNullable(enqueueStrategy); }
    public Optional<RequestState> state() { return Optional.ofNullable(state); }
    /** jcrawler-only: {@code "base64"} when the payload is binary and stored base64-encoded. */
    public Optional<String> payloadEncoding() { return Optional.ofNullable(payloadEncoding); }

    public void setSkipNavigation(Boolean v) { skipNavigation = v; }
    public void setCrawlDepth(Integer v) { crawlDepth = v; }
    public void setSessionId(String v) { sessionId = v; }
    public void setMaxRetries(Integer v) { maxRetries = v; }
    public void setEnqueueStrategy(EnqueueStrategy v) { enqueueStrategy = v; }
    public void setState(RequestState v) { state = v; }
    public void setPayloadEncoding(String v) { payloadEncoding = v; }

    public boolean isEmpty() {
        return skipNavigation == null && crawlDepth == null && sessionId == null && maxRetries == null
                && enqueueStrategy == null && state == null && payloadEncoding == null;
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        if (skipNavigation != null) m.put("skipNavigation", skipNavigation);
        if (crawlDepth != null) m.put("crawlDepth", crawlDepth);
        if (sessionId != null) m.put("sessionId", sessionId);
        if (maxRetries != null) m.put("maxRetries", maxRetries);
        if (enqueueStrategy != null) m.put("enqueueStrategy", enqueueStrategy.value());
        if (state != null) m.put("state", state.ordinal());
        if (payloadEncoding != null) m.put("payloadEncoding", payloadEncoding);
        return m;
    }

    public static RequestInternals fromMap(Map<String, ?> m) {
        RequestInternals r = new RequestInternals();
        if (m == null) {
            return r;
        }
        Object v;
        if ((v = m.get("skipNavigation")) instanceof Boolean b) r.skipNavigation = b;
        if ((v = m.get("crawlDepth")) instanceof Number n) r.crawlDepth = n.intValue();
        if ((v = m.get("sessionId")) instanceof String s) r.sessionId = s;
        if ((v = m.get("maxRetries")) instanceof Number n) r.maxRetries = n.intValue();
        if ((v = m.get("enqueueStrategy")) instanceof String s) {
            try {
                r.enqueueStrategy = EnqueueStrategy.fromValue(s);
            } catch (IllegalArgumentException ignored) {
                // unknown strategy: leave unset
            }
        }
        v = m.get("state");
        if (v instanceof Number n && n.intValue() >= 0 && n.intValue() < RequestState.values().length) {
            r.state = RequestState.values()[n.intValue()];
        }
        if ((v = m.get("payloadEncoding")) instanceof String s) r.payloadEncoding = s;
        return r;
    }

    public RequestInternals copy() {
        return fromMap(toMap());
    }
}
