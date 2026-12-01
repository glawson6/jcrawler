package net.taptech.jcrawler.basic.facade;

import net.taptech.jcrawler.utils.url.EnqueueStrategy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * A crawl described as data. Jackson-serializable, so it maps one to one onto CLI switches and tool parameters.
 */
public record CrawlRequest(
        List<String> startUrls,
        EnqueueStrategy strategy,
        List<String> includeGlobs,
        List<String> excludeGlobs,
        Optional<Long> maxRequests,
        Optional<Integer> maxDepth,
        Optional<String> selector,
        Set<CrawlField> fields,
        boolean respectRobots,
        CrawlMode mode,
        boolean headless,
        List<String> proxyUrls,
        Optional<Duration> timeout,
        Optional<Integer> concurrency,
        Optional<String> datasetName,
        Map<String, Object> extra,
        Optional<String> httpEngine) {

    public static final long DEFAULT_MAX_REQUESTS = 20;

    public CrawlRequest {
        if (startUrls == null || startUrls.isEmpty()) throw new IllegalArgumentException("at least one start URL is required");
        startUrls = List.copyOf(startUrls);
        strategy = strategy == null ? EnqueueStrategy.SAME_HOSTNAME : strategy;
        includeGlobs = includeGlobs == null ? List.of() : List.copyOf(includeGlobs);
        excludeGlobs = excludeGlobs == null ? List.of() : List.copyOf(excludeGlobs);
        maxRequests = maxRequests == null ? Optional.of(DEFAULT_MAX_REQUESTS) : maxRequests;
        maxDepth = maxDepth == null ? Optional.empty() : maxDepth;
        selector = selector == null ? Optional.empty() : selector;
        fields = fields == null || fields.isEmpty() ? EnumSet.of(CrawlField.TITLE, CrawlField.TEXT) : EnumSet.copyOf(fields);
        if (selector.isPresent()) {
            Set<CrawlField> withSelected = EnumSet.copyOf(fields);
            withSelected.add(CrawlField.SELECTED);
            fields = withSelected;
        }
        mode = mode == null ? CrawlMode.HTTP : mode;
        proxyUrls = proxyUrls == null ? List.of() : List.copyOf(proxyUrls);
        timeout = timeout == null ? Optional.empty() : timeout;
        concurrency = concurrency == null ? Optional.empty() : concurrency;
        datasetName = datasetName == null ? Optional.empty() : datasetName;
        extra = extra == null ? Map.of() : Map.copyOf(extra);
        httpEngine = httpEngine == null ? Optional.empty() : httpEngine;
    }

    public static Builder builder(String... startUrls) {
        return new Builder().startUrls(List.of(startUrls));
    }

    public static Builder builder(List<String> startUrls) {
        return new Builder().startUrls(startUrls);
    }

    public static final class Builder {
        private final List<String> startUrls = new ArrayList<>();
        private EnqueueStrategy strategy = EnqueueStrategy.SAME_HOSTNAME;
        private final List<String> includeGlobs = new ArrayList<>();
        private final List<String> excludeGlobs = new ArrayList<>();
        private Long maxRequests = DEFAULT_MAX_REQUESTS;
        private Integer maxDepth;
        private String selector;
        private final Set<CrawlField> fields = EnumSet.noneOf(CrawlField.class);
        private boolean respectRobots;
        private CrawlMode mode = CrawlMode.HTTP;
        private boolean headless = true;
        private final List<String> proxyUrls = new ArrayList<>();
        private Duration timeout;
        private Integer concurrency;
        private String datasetName;
        private final Map<String, Object> extra = new LinkedHashMap<>();
        private String httpEngine;

        public Builder startUrls(List<String> v) { startUrls.addAll(v); return this; }
        public Builder startUrl(String v) { startUrls.add(v); return this; }
        public Builder strategy(EnqueueStrategy v) { strategy = v; return this; }
        public Builder includeGlobs(List<String> v) { includeGlobs.addAll(v); return this; }
        public Builder excludeGlobs(List<String> v) { excludeGlobs.addAll(v); return this; }
        /** {@code null} removes the limit. */
        public Builder maxRequests(Long v) { maxRequests = v; return this; }
        public Builder unlimitedRequests() { maxRequests = null; return this; }
        public Builder maxDepth(Integer v) { maxDepth = v; return this; }
        public Builder selector(String v) { selector = v; return this; }
        public Builder fields(Set<CrawlField> v) { fields.addAll(v); return this; }
        public Builder field(CrawlField v) { fields.add(v); return this; }
        public Builder respectRobots(boolean v) { respectRobots = v; return this; }
        public Builder mode(CrawlMode v) { mode = v; return this; }
        public Builder headless(boolean v) { headless = v; return this; }
        public Builder proxyUrls(List<String> v) { proxyUrls.addAll(v); return this; }
        public Builder timeout(Duration v) { timeout = v; return this; }
        public Builder concurrency(Integer v) { concurrency = v; return this; }
        public Builder datasetName(String v) { datasetName = v; return this; }
        public Builder extra(String key, Object value) { extra.put(key, value); return this; }
        /** HTTP engine name ({@code jdk} default, {@code netty} with jcrawler-http-reactor-netty). */
        public Builder httpEngine(String v) { httpEngine = v; return this; }

        public CrawlRequest build() {
            return new CrawlRequest(startUrls, strategy, includeGlobs, excludeGlobs, Optional.ofNullable(maxRequests), Optional.ofNullable(maxDepth),
                    Optional.ofNullable(selector), fields, respectRobots, mode, headless, proxyUrls, Optional.ofNullable(timeout),
                    Optional.ofNullable(concurrency), Optional.ofNullable(datasetName), extra, Optional.ofNullable(httpEngine));
        }
    }
}
