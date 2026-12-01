package net.taptech.jcrawler.playwright.utils;

import net.taptech.jcrawler.basic.links.RequestTransform;
import net.taptech.jcrawler.utils.glob.UrlPattern;
import net.taptech.jcrawler.utils.url.EnqueueStrategy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Options of {@link PlaywrightUtils#enqueueLinksByClickingElements}.
 *
 * <p>Ported from packages/playwright-crawler/src/internals/enqueue-links/click-elements.ts
 * ({@code EnqueueLinksByClickingElementsOptions}); globs, regexps and pseudo-URLs are all {@link UrlPattern}s.
 */
public record ClickElementsOptions(
        String selector,
        Optional<Duration> clickTimeout,
        Map<String, Object> userData,
        Optional<String> label,
        List<UrlPattern> include,
        List<UrlPattern> exclude,
        Optional<RequestTransform> transformRequestFunction,
        Duration waitForPageIdle,
        Duration maxWaitForPageIdle,
        boolean forefront,
        Optional<EnqueueStrategy> strategy,
        Optional<String> baseUrl) {

    public ClickElementsOptions {
        if (selector == null || selector.isBlank()) throw new IllegalArgumentException("selector is required");
        clickTimeout = clickTimeout == null ? Optional.empty() : clickTimeout;
        userData = userData == null ? Map.of() : Map.copyOf(userData);
        label = label == null ? Optional.empty() : label;
        include = include == null ? List.of() : List.copyOf(include);
        exclude = exclude == null ? List.of() : List.copyOf(exclude);
        transformRequestFunction = transformRequestFunction == null ? Optional.empty() : transformRequestFunction;
        waitForPageIdle = waitForPageIdle == null ? Duration.ofSeconds(1) : waitForPageIdle;
        maxWaitForPageIdle = maxWaitForPageIdle == null ? Duration.ofSeconds(5) : maxWaitForPageIdle;
        strategy = strategy == null ? Optional.empty() : strategy;
        baseUrl = baseUrl == null ? Optional.empty() : baseUrl;
    }

    public static Builder builder(String selector) {
        return new Builder(selector);
    }

    public static final class Builder {
        private final String selector;
        private Duration clickTimeout;
        private final Map<String, Object> userData = new LinkedHashMap<>();
        private String label;
        private final List<UrlPattern> include = new ArrayList<>();
        private final List<UrlPattern> exclude = new ArrayList<>();
        private RequestTransform transformRequestFunction;
        private Duration waitForPageIdle = Duration.ofSeconds(1);
        private Duration maxWaitForPageIdle = Duration.ofSeconds(5);
        private boolean forefront;
        private EnqueueStrategy strategy;
        private String baseUrl;

        private Builder(String selector) { this.selector = selector; }

        public Builder clickTimeout(Duration v) { clickTimeout = v; return this; }
        public Builder userData(Map<String, Object> v) { userData.putAll(v); return this; }
        public Builder label(String v) { label = v; return this; }
        public Builder include(UrlPattern... v) { include.addAll(List.of(v)); return this; }
        public Builder includeGlobs(String... globs) { for (String g : globs) include.add(UrlPattern.glob(g)); return this; }
        public Builder exclude(UrlPattern... v) { exclude.addAll(List.of(v)); return this; }
        public Builder excludeGlobs(String... globs) { for (String g : globs) exclude.add(UrlPattern.glob(g)); return this; }
        public Builder transformRequestFunction(RequestTransform v) { transformRequestFunction = v; return this; }
        public Builder waitForPageIdle(Duration v) { waitForPageIdle = v; return this; }
        public Builder maxWaitForPageIdle(Duration v) { maxWaitForPageIdle = v; return this; }
        public Builder forefront(boolean v) { forefront = v; return this; }
        public Builder strategy(EnqueueStrategy v) { strategy = v; return this; }
        public Builder baseUrl(String v) { baseUrl = v; return this; }

        public ClickElementsOptions build() {
            return new ClickElementsOptions(selector, Optional.ofNullable(clickTimeout), userData, Optional.ofNullable(label), include, exclude,
                    Optional.ofNullable(transformRequestFunction), waitForPageIdle, maxWaitForPageIdle, forefront, Optional.ofNullable(strategy), Optional.ofNullable(baseUrl));
        }
    }
}
