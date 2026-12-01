package net.taptech.jcrawler.request;

import net.taptech.jcrawler.utils.url.EnqueueStrategy;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.TreeMap;

/**
 * Options for creating a {@link Request}.
 *
 * <p>Ported from packages/core/src/request.ts ({@code RequestOptions}).
 */
public record RequestOptions(
        String url,
        Optional<String> uniqueKey,
        HttpMethod method,
        Optional<byte[]> payload,
        Map<String, String> headers,
        Map<String, Object> userData,
        Optional<String> label,
        boolean noRetry,
        boolean keepUrlFragment,
        boolean useExtendedUniqueKey,
        boolean alwaysEnqueue,
        Optional<String> sessionId,
        Optional<Boolean> skipNavigation,
        OptionalInt crawlDepth,
        OptionalInt maxRetries,
        Optional<EnqueueStrategy> enqueueStrategy) {

    public RequestOptions {
        Objects.requireNonNull(url, "url");
        if (url.isBlank()) {
            throw new IllegalArgumentException("url must not be blank");
        }
        Objects.requireNonNull(method, "method");
        if (method == HttpMethod.GET && payload.isPresent()) {
            throw new IllegalArgumentException("Request with GET method cannot have a payload.");
        }
        if (uniqueKey.isPresent() && alwaysEnqueue) {
            throw new IllegalArgumentException("The 'alwaysEnqueue' option cannot be used together with a custom 'uniqueKey'.");
        }
        TreeMap<String, String> h = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (headers != null) {
            h.putAll(headers);
        }
        headers = Map.copyOf(h);
        userData = userData == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(userData));
    }

    public static RequestOptions of(String url) {
        return builder(url).build();
    }

    public static Builder builder(String url) {
        return new Builder(url);
    }

    public Builder toBuilder() {
        Builder b = new Builder(url);
        b.uniqueKey = uniqueKey.orElse(null);
        b.method = method;
        b.payload = payload.orElse(null);
        b.headers.putAll(headers);
        b.userData.putAll(userData);
        b.label = label.orElse(null);
        b.noRetry = noRetry;
        b.keepUrlFragment = keepUrlFragment;
        b.useExtendedUniqueKey = useExtendedUniqueKey;
        b.alwaysEnqueue = alwaysEnqueue;
        b.sessionId = sessionId.orElse(null);
        b.skipNavigation = skipNavigation.orElse(null);
        b.crawlDepth = crawlDepth.isPresent() ? crawlDepth.getAsInt() : null;
        b.maxRetries = maxRetries.isPresent() ? maxRetries.getAsInt() : null;
        b.enqueueStrategy = enqueueStrategy.orElse(null);
        return b;
    }

    public static final class Builder {
        private String url;
        private String uniqueKey;
        private HttpMethod method = HttpMethod.GET;
        private byte[] payload;
        private final Map<String, String> headers = new LinkedHashMap<>();
        private final Map<String, Object> userData = new LinkedHashMap<>();
        private String label;
        private boolean noRetry;
        private boolean keepUrlFragment;
        private boolean useExtendedUniqueKey;
        private boolean alwaysEnqueue;
        private String sessionId;
        private Boolean skipNavigation;
        private Integer crawlDepth;
        private Integer maxRetries;
        private EnqueueStrategy enqueueStrategy;

        Builder(String url) {
            this.url = url;
        }

        public Builder url(String v) { url = v; return this; }
        public Builder uniqueKey(String v) { uniqueKey = v; return this; }
        public Builder method(HttpMethod v) { method = v; return this; }
        public Builder method(String v) { method = HttpMethod.parse(v); return this; }
        public Builder payload(byte[] v) { payload = v; return this; }
        public Builder payload(String v) { payload = v == null ? null : v.getBytes(java.nio.charset.StandardCharsets.UTF_8); return this; }
        public Builder header(String name, String value) { headers.put(name, value); return this; }
        public Builder headers(Map<String, String> v) { headers.putAll(v); return this; }
        public Builder userData(Map<String, Object> v) { userData.putAll(v); return this; }
        public Builder userData(String key, Object value) { userData.put(key, value); return this; }
        public Builder label(String v) { label = v; return this; }
        public Builder noRetry(boolean v) { noRetry = v; return this; }
        public Builder keepUrlFragment(boolean v) { keepUrlFragment = v; return this; }
        public Builder useExtendedUniqueKey(boolean v) { useExtendedUniqueKey = v; return this; }
        public Builder alwaysEnqueue(boolean v) { alwaysEnqueue = v; return this; }
        public Builder sessionId(String v) { sessionId = v; return this; }
        public Builder skipNavigation(Boolean v) { skipNavigation = v; return this; }
        public Builder crawlDepth(Integer v) { crawlDepth = v; return this; }
        public Builder maxRetries(Integer v) { maxRetries = v; return this; }
        public Builder enqueueStrategy(EnqueueStrategy v) { enqueueStrategy = v; return this; }
        public Builder enqueueStrategy(String v) { enqueueStrategy = v == null ? null : EnqueueStrategy.fromValue(v.toLowerCase(Locale.ROOT)); return this; }

        public RequestOptions build() {
            return new RequestOptions(url, Optional.ofNullable(uniqueKey), method, Optional.ofNullable(payload),
                    headers, userData, Optional.ofNullable(label), noRetry, keepUrlFragment, useExtendedUniqueKey,
                    alwaysEnqueue, Optional.ofNullable(sessionId), Optional.ofNullable(skipNavigation),
                    crawlDepth == null ? OptionalInt.empty() : OptionalInt.of(crawlDepth),
                    maxRetries == null ? OptionalInt.empty() : OptionalInt.of(maxRetries),
                    Optional.ofNullable(enqueueStrategy));
        }
    }
}
