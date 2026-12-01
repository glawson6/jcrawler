package net.taptech.jcrawler.utils.sitemap;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

import net.taptech.jcrawler.utils.fetch.JdkUrlFetcher;
import net.taptech.jcrawler.utils.fetch.UrlFetcher;
import net.taptech.jcrawler.utils.url.EnqueueStrategy;

/**
 * Options of {@link SitemapParser}.
 *
 * <p>Ported from {@code ParseSitemapOptions} in {@code packages/utils/src/internals/sitemap.ts}.
 */
public record ParseOptions(
        UrlFetcher fetcher,
        Optional<String> proxyUrl,
        boolean emitNestedSitemaps,
        int maxDepth,
        int sitemapRetries,
        Duration timeout,
        boolean reportNetworkErrors,
        Predicate<String> nestedSitemapFilter,
        EnqueueStrategy enqueueStrategy) {

    public ParseOptions {
        Objects.requireNonNull(fetcher, "fetcher");
        proxyUrl = proxyUrl == null ? Optional.empty() : proxyUrl;
        if (maxDepth < 0) {
            throw new IllegalArgumentException("maxDepth must not be negative");
        }
        if (sitemapRetries < 0) {
            throw new IllegalArgumentException("sitemapRetries must not be negative");
        }
        timeout = timeout == null ? Duration.ofSeconds(30) : timeout;
        nestedSitemapFilter = nestedSitemapFilter == null ? url -> true : nestedSitemapFilter;
        enqueueStrategy = enqueueStrategy == null ? EnqueueStrategy.SAME_HOSTNAME : enqueueStrategy;
    }

    public static ParseOptions defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public Builder toBuilder() {
        Builder b = new Builder();
        b.fetcher = fetcher;
        b.proxyUrl = proxyUrl.orElse(null);
        b.emitNestedSitemaps = emitNestedSitemaps;
        b.maxDepth = maxDepth;
        b.sitemapRetries = sitemapRetries;
        b.timeout = timeout;
        b.reportNetworkErrors = reportNetworkErrors;
        b.nestedSitemapFilter = nestedSitemapFilter;
        b.enqueueStrategy = enqueueStrategy;
        return b;
    }

    public static final class Builder {
        private UrlFetcher fetcher;
        private String proxyUrl;
        private boolean emitNestedSitemaps;
        private int maxDepth = Integer.MAX_VALUE;
        private int sitemapRetries = 3;
        private Duration timeout = Duration.ofSeconds(30);
        private boolean reportNetworkErrors = true;
        private Predicate<String> nestedSitemapFilter;
        private EnqueueStrategy enqueueStrategy = EnqueueStrategy.SAME_HOSTNAME;

        public Builder fetcher(UrlFetcher value) {
            this.fetcher = value;
            return this;
        }

        public Builder proxyUrl(String value) {
            this.proxyUrl = value;
            return this;
        }

        public Builder emitNestedSitemaps(boolean value) {
            this.emitNestedSitemaps = value;
            return this;
        }

        public Builder maxDepth(int value) {
            this.maxDepth = value;
            return this;
        }

        public Builder sitemapRetries(int value) {
            this.sitemapRetries = value;
            return this;
        }

        public Builder timeout(Duration value) {
            this.timeout = value;
            return this;
        }

        public Builder reportNetworkErrors(boolean value) {
            this.reportNetworkErrors = value;
            return this;
        }

        public Builder nestedSitemapFilter(Predicate<String> value) {
            this.nestedSitemapFilter = value;
            return this;
        }

        public Builder enqueueStrategy(EnqueueStrategy value) {
            this.enqueueStrategy = value;
            return this;
        }

        public ParseOptions build() {
            UrlFetcher effectiveFetcher = fetcher == null ? new JdkUrlFetcher() : fetcher;
            return new ParseOptions(effectiveFetcher, Optional.ofNullable(proxyUrl), emitNestedSitemaps, maxDepth,
                    sitemapRetries, timeout, reportNetworkErrors, nestedSitemapFilter, enqueueStrategy);
        }
    }
}
