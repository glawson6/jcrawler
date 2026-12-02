package net.taptech.jcrawler.request;

import net.taptech.jcrawler.core.Json;
import net.taptech.jcrawler.utils.Hashing;
import net.taptech.jcrawler.utils.url.EnqueueStrategy;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.TreeMap;

/**
 * A request to be processed by a crawler. Mutable; owned by one task at a time. Serializes to Crawlee's
 * {@code RequestSchema} shape with the hidden crawler state under {@code userData.__crawlee}.
 *
 * <p>Ported from packages/core/src/request.ts and
 * packages/basic-crawler/src/internals/crawling-request.ts ({@code CrawlingRequest}).
 */
public final class Request {

    private String id;
    private String url;
    private String loadedUrl;
    private final String uniqueKey;
    private final HttpMethod method;
    private final byte[] payload;
    private boolean noRetry;
    private int retryCount;
    private final List<String> errorMessages = new ArrayList<>();
    private final Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final Map<String, Object> userData = new LinkedHashMap<>();
    private Instant handledAt;
    private final RequestInternals internals;

    public Request(RequestOptions o) {
        Objects.requireNonNull(o, "options");
        this.url = o.url();
        this.method = o.method();
        this.payload = o.payload().orElse(null);
        this.noRetry = o.noRetry();
        this.headers.putAll(o.headers());
        this.userData.putAll(o.userData());
        this.internals = RequestInternals.fromMap(extractInternals(this.userData));
        this.userData.remove(RequestInternals.KEY);
        if (o.label().isPresent()) {
            this.userData.put("label", o.label().get());
        }
        this.uniqueKey = o.uniqueKey().orElseGet(() -> UniqueKey.compute(
                url, method, payload, o.keepUrlFragment(), o.useExtendedUniqueKey(), o.alwaysEnqueue()));
        if (o.skipNavigation().isPresent()) internals.setSkipNavigation(o.skipNavigation().get());
        if (o.sessionId().isPresent()) internals.setSessionId(o.sessionId().get());
        if (o.maxRetries().isPresent()) internals.setMaxRetries(o.maxRetries().getAsInt());
        // ??= semantics: do not overwrite values already carried in __crawlee
        if (internals.crawlDepth().isEmpty() && o.crawlDepth().isPresent()) internals.setCrawlDepth(o.crawlDepth().getAsInt());
        if (internals.enqueueStrategy().isEmpty() && o.enqueueStrategy().isPresent()) internals.setEnqueueStrategy(o.enqueueStrategy().get());
    }

    public static Request of(String url) {
        return new Request(RequestOptions.of(url));
    }

    public static Request of(RequestOptions options) {
        return new Request(options);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> extractInternals(Map<String, Object> userData) {
        Object raw = userData.get(RequestInternals.KEY);
        return raw instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    // --- identity ---

    public Optional<String> id() { return Optional.ofNullable(id); }
    public void setId(String id) { this.id = id; }
    public String url() { return url; }
    public void setUrl(String url) { this.url = Objects.requireNonNull(url); }
    public Optional<String> loadedUrl() { return Optional.ofNullable(loadedUrl); }
    public void setLoadedUrl(String loadedUrl) { this.loadedUrl = loadedUrl; }
    public String uniqueKey() { return uniqueKey; }
    public HttpMethod method() { return method; }
    public Optional<byte[]> payload() { return Optional.ofNullable(payload); }
    public Optional<String> payloadAsString() { return payload().map(p -> new String(p, StandardCharsets.UTF_8)); }

    // --- retry state ---

    public boolean noRetry() { return noRetry; }
    public void setNoRetry(boolean noRetry) { this.noRetry = noRetry; }
    public int retryCount() { return retryCount; }
    public void setRetryCount(int retryCount) { this.retryCount = retryCount; }
    public List<String> errorMessages() { return errorMessages; }

    /** Records an error on the request. Stack traces are appended unless {@code omitStack}. */
    public void pushErrorMessage(Throwable error, boolean omitStack) {
        if (omitStack || error == null) {
            errorMessages.add(error == null ? "null" : String.valueOf(error.getMessage() == null ? error.toString() : error.getMessage()));
            return;
        }
        StringWriter sw = new StringWriter();
        error.printStackTrace(new PrintWriter(sw));
        errorMessages.add(sw.toString().trim());
    }

    // --- headers / user data ---

    /** Live, case-insensitive header map. */
    public Map<String, String> headers() { return headers; }

    /** Live user data (never contains {@code __crawlee}). */
    public Map<String, Object> userData() { return userData; }

    public void setUserData(Map<String, Object> data) {
        userData.clear();
        if (data != null) {
            userData.putAll(data);
            userData.remove(RequestInternals.KEY);
        }
    }

    public Optional<String> label() {
        Object l = userData.get("label");
        return l instanceof String s ? Optional.of(s) : Optional.empty();
    }

    public void setLabel(String label) {
        if (label == null) {
            userData.remove("label");
        } else {
            userData.put("label", label);
        }
    }

    public Optional<Instant> handledAt() { return Optional.ofNullable(handledAt); }
    public void setHandledAt(Instant handledAt) { this.handledAt = handledAt; }

    public RequestInternals internals() { return internals; }

    // --- CrawlingRequest accessors ---

    public boolean skipNavigation() { return internals.skipNavigation().orElse(false); }
    public void setSkipNavigation(boolean v) { internals.setSkipNavigation(v); }
    public int crawlDepth() { return internals.crawlDepth().orElse(0); }
    public void setCrawlDepth(int v) { internals.setCrawlDepth(v); }
    public Optional<String> sessionId() { return internals.sessionId(); }
    public void setSessionId(String v) { internals.setSessionId(v); }
    public OptionalInt maxRetries() { return internals.maxRetries(); }
    public void setMaxRetries(Integer v) { internals.setMaxRetries(v); }
    public RequestState state() { return internals.state().orElse(RequestState.UNPROCESSED); }
    public void setState(RequestState v) { internals.setState(v); }
    public Optional<EnqueueStrategy> enqueueStrategy() { return internals.enqueueStrategy(); }
    public void setEnqueueStrategy(EnqueueStrategy v) { internals.setEnqueueStrategy(v); }

    // --- persistence ---

    public StoredRequest toStored() {
        Map<String, Object> ud = new LinkedHashMap<>(userData);
        RequestInternals snapshot = internals.copy();
        String payloadText = null;
        if (payload != null) {
            if (isValidUtf8(payload)) {
                payloadText = new String(payload, StandardCharsets.UTF_8);
                snapshot.setPayloadEncoding(null);
            } else {
                payloadText = Base64.getEncoder().encodeToString(payload);
                snapshot.setPayloadEncoding("base64");
            }
        }
        if (!snapshot.isEmpty()) {
            ud.put(RequestInternals.KEY, snapshot.toMap());
        }
        return new StoredRequest(id, url, uniqueKey, method.name(), payloadText, noRetry, retryCount,
                new ArrayList<>(errorMessages), new LinkedHashMap<>(headers), ud,
                handledAt == null ? null : Json.formatCrawleeTimestamp(handledAt), loadedUrl);
    }

    @SuppressWarnings("unchecked")
    public static Request fromStored(StoredRequest s) {
        Objects.requireNonNull(s, "stored");
        Map<String, Object> ud = s.userData() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(s.userData());
        Object rawInternals = ud.get(RequestInternals.KEY);
        RequestInternals internals = RequestInternals.fromMap(rawInternals instanceof Map<?, ?> m ? (Map<String, Object>) m : null);
        byte[] payload = null;
        if (s.payload() != null) {
            payload = internals.payloadEncoding().filter("base64"::equals).isPresent()
                    ? Base64.getDecoder().decode(s.payload())
                    : s.payload().getBytes(StandardCharsets.UTF_8);
        }
        RequestOptions.Builder b = RequestOptions.builder(s.url())
                .uniqueKey(s.uniqueKey())
                .method(s.method() == null ? HttpMethod.GET : HttpMethod.parse(s.method()))
                .noRetry(Boolean.TRUE.equals(s.noRetry()))
                .userData(ud);
        if (payload != null) {
            b.payload(payload);
        }
        if (s.headers() != null) {
            b.headers(s.headers());
        }
        Request r = new Request(b.build());
        r.id = s.id();
        r.loadedUrl = s.loadedUrl();
        r.retryCount = s.retryCount() == null ? 0 : s.retryCount();
        if (s.errorMessages() != null) {
            for (String e : s.errorMessages()) {
                r.errorMessages.add(e == null ? "null" : e);
            }
        }
        r.handledAt = parseInstant(s.handledAt());
        return r;
    }

    public String toJson() {
        return Json.stringify(toStored());
    }

    public static Request fromJson(String json) {
        return fromStored(Json.parse(json, StoredRequest.class));
    }

    /** Computes the storage id for this request's unique key (same hash as Crawlee's backends). */
    public String computeId() {
        return Hashing.requestId(uniqueKey);
    }

    static Instant parseInstant(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(s);
        } catch (RuntimeException e) {
            try {
                return Instant.ofEpochMilli(Long.parseLong(s));
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
    }

    private static boolean isValidUtf8(byte[] bytes) {
        try {
            StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes));
            return true;
        } catch (CharacterCodingException e) {
            return false;
        }
    }

    @Override
    public String toString() {
        return "Request[" + method + " " + url + " key=" + uniqueKey + " retries=" + retryCount + "]";
    }
}
