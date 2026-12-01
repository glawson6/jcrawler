package net.taptech.jcrawler.basic.links;

import net.taptech.jcrawler.basic.crawler.SkippedRequestCallback;
import net.taptech.jcrawler.utils.glob.UrlPattern;
import net.taptech.jcrawler.utils.url.EnqueueStrategy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Options for {@code context.addRequests()} and {@code enqueueLinks()}.
 *
 * <p>Ported from packages/basic-crawler/src/internals/enqueue-links/shared.ts ({@code EnqueueLinksOptions}).
 */
public record EnqueueUrlsOptions(
        Optional<String> selector,
        Optional<String> baseUrl,
        Optional<Long> limit,
        Map<String, Object> userData,
        Optional<String> label,
        Optional<String> sessionId,
        Optional<Boolean> skipNavigation,
        List<UrlPattern> include,
        List<UrlPattern> exclude,
        Optional<RequestTransform> transformRequestFunction,
        Optional<EnqueueStrategy> strategy,
        boolean forefront,
        boolean waitForAllRequestsToBeAdded,
        Optional<SkippedRequestCallback> onSkippedRequest,
        Optional<Integer> batchSize,
        Optional<Duration> waitBetweenBatches) {

    public EnqueueUrlsOptions {
        userData = userData == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(userData));
        include = include == null ? List.of() : List.copyOf(include);
        exclude = exclude == null ? List.of() : List.copyOf(exclude);
        if (limit.isPresent() && limit.get() < 0) {
            throw new IllegalArgumentException("limit must be non-negative");
        }
    }

    public static EnqueueUrlsOptions defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public Builder toBuilder() {
        Builder b = new Builder();
        b.selector = selector.orElse(null);
        b.baseUrl = baseUrl.orElse(null);
        b.limit = limit.orElse(null);
        b.userData.putAll(userData);
        b.label = label.orElse(null);
        b.sessionId = sessionId.orElse(null);
        b.skipNavigation = skipNavigation.orElse(null);
        b.include.addAll(include);
        b.exclude.addAll(exclude);
        b.transform = transformRequestFunction.orElse(null);
        b.strategy = strategy.orElse(null);
        b.forefront = forefront;
        b.waitForAll = waitForAllRequestsToBeAdded;
        b.onSkipped = onSkippedRequest.orElse(null);
        b.batchSize = batchSize.orElse(null);
        b.waitBetweenBatches = waitBetweenBatches.orElse(null);
        return b;
    }

    public static final class Builder {
        private String selector;
        private String baseUrl;
        private Long limit;
        private final Map<String, Object> userData = new LinkedHashMap<>();
        private String label;
        private String sessionId;
        private Boolean skipNavigation;
        private final List<UrlPattern> include = new ArrayList<>();
        private final List<UrlPattern> exclude = new ArrayList<>();
        private RequestTransform transform;
        private EnqueueStrategy strategy;
        private boolean forefront;
        private boolean waitForAll;
        private SkippedRequestCallback onSkipped;
        private Integer batchSize;
        private Duration waitBetweenBatches;

        public Builder selector(String v) { selector = v; return this; }
        public Builder baseUrl(String v) { baseUrl = v; return this; }
        public Builder limit(Long v) { limit = v; return this; }
        public Builder userData(Map<String, Object> v) { userData.putAll(v); return this; }
        public Builder userData(String k, Object v) { userData.put(k, v); return this; }
        public Builder label(String v) { label = v; return this; }
        public Builder sessionId(String v) { sessionId = v; return this; }
        public Builder skipNavigation(Boolean v) { skipNavigation = v; return this; }
        public Builder include(UrlPattern... patterns) { include.addAll(List.of(patterns)); return this; }
        public Builder include(List<UrlPattern> patterns) { include.addAll(patterns); return this; }
        public Builder includeGlobs(String... globs) { for (String g : globs) include.add(UrlPattern.glob(g)); return this; }
        public Builder exclude(UrlPattern... patterns) { exclude.addAll(List.of(patterns)); return this; }
        public Builder exclude(List<UrlPattern> patterns) { exclude.addAll(patterns); return this; }
        public Builder excludeGlobs(String... globs) { for (String g : globs) exclude.add(UrlPattern.glob(g)); return this; }
        public Builder transformRequestFunction(RequestTransform v) { transform = v; return this; }
        public Builder strategy(EnqueueStrategy v) { strategy = v; return this; }
        public Builder forefront(boolean v) { forefront = v; return this; }
        public Builder waitForAllRequestsToBeAdded(boolean v) { waitForAll = v; return this; }
        public Builder onSkippedRequest(SkippedRequestCallback v) { onSkipped = v; return this; }
        public Builder batchSize(Integer v) { batchSize = v; return this; }
        public Builder waitBetweenBatches(Duration v) { waitBetweenBatches = v; return this; }

        public EnqueueUrlsOptions build() {
            return new EnqueueUrlsOptions(Optional.ofNullable(selector), Optional.ofNullable(baseUrl), Optional.ofNullable(limit),
                    userData, Optional.ofNullable(label), Optional.ofNullable(sessionId), Optional.ofNullable(skipNavigation),
                    include, exclude, Optional.ofNullable(transform), Optional.ofNullable(strategy), forefront, waitForAll,
                    Optional.ofNullable(onSkipped), Optional.ofNullable(batchSize), Optional.ofNullable(waitBetweenBatches));
        }
    }
}
