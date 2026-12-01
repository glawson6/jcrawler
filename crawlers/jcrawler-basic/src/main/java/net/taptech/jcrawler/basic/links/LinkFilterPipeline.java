package net.taptech.jcrawler.basic.links;

import net.taptech.jcrawler.basic.crawler.SkippedRequestReason;
import net.taptech.jcrawler.request.Request;
import net.taptech.jcrawler.request.RequestInternals;
import net.taptech.jcrawler.request.RequestOptions;
import net.taptech.jcrawler.request.RequestSource;
import net.taptech.jcrawler.utils.glob.UrlPattern;
import net.taptech.jcrawler.utils.url.EnqueueStrategy;
import net.taptech.jcrawler.utils.url.Urls;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * The filtering {@code crawler.addRequests()} / {@code enqueueLinks()} apply to every source, in Crawlee's order:
 * build options (resolve against {@code baseUrl}) → depth → exclude → include → strategy → robots.txt →
 * transform → validation → {@link Request}. Skips are reported through a callback with their reason.
 *
 * <p>Ported from packages/basic-crawler/src/internals/enqueue-links/shared.ts and the {@code addRequests}
 * method of packages/basic-crawler/src/internals/basic-crawler.ts.
 */
public final class LinkFilterPipeline {

    /** A source that was not enqueued and why. */
    public record Skipped(String url, Optional<RequestOptions> options, SkippedRequestReason reason) {
    }

    /** Robots.txt gate; may fetch. */
    @FunctionalInterface
    public interface RobotsGate {
        boolean isAllowed(String url) throws Exception;
    }

    /** Per-request user-data validation hook (router schemas). */
    @FunctionalInterface
    public interface OptionsValidator {
        void validate(RequestOptions options) throws Exception;
    }

    public record Settings(
            EnqueueUrlsOptions options,
            EnqueueStrategy strategy,
            Optional<Integer> maxCrawlDepth,
            RobotsGate robots,
            OptionsValidator validator,
            Consumer<Skipped> onSkipped) {

        public Settings {
            robots = robots == null ? url -> true : robots;
            validator = validator == null ? o -> { } : validator;
            onSkipped = onSkipped == null ? s -> { } : onSkipped;
        }
    }

    private LinkFilterPipeline() {
    }

    /** Lazily filters {@code sources} into requests, reporting skips as they happen. */
    public static Iterable<Request> filter(Iterable<? extends RequestSource> sources, Settings settings) {
        return () -> new Iterator<>() {
            private final Iterator<? extends RequestSource> it = sources.iterator();
            private Request next;

            @Override
            public boolean hasNext() {
                while (next == null && it.hasNext()) {
                    next = process(it.next(), settings).orElse(null);
                }
                return next != null;
            }

            @Override
            public Request next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                Request r = next;
                next = null;
                return r;
            }
        };
    }

    /** Runs the whole chain for one source. */
    public static Optional<Request> process(RequestSource source, Settings settings) {
        EnqueueUrlsOptions options = settings.options();
        Optional<RequestOptions> built = createRequestOptions(source, options, settings.strategy());
        if (built.isEmpty()) {
            return Optional.empty(); // invalid URL, silently dropped
        }
        RequestOptions opts = built.get();
        if (settings.maxCrawlDepth().isPresent() && opts.crawlDepth().orElse(0) > settings.maxCrawlDepth().get()) {
            settings.onSkipped().accept(new Skipped(opts.url(), Optional.of(opts), SkippedRequestReason.DEPTH));
            return Optional.empty();
        }
        if (!matchesPatterns(opts.url(), options.include(), options.exclude())) {
            settings.onSkipped().accept(new Skipped(opts.url(), Optional.of(opts), SkippedRequestReason.FILTERS));
            return Optional.empty();
        }
        if (options.baseUrl().isPresent() && Urls.tryParse(options.baseUrl().get()).isPresent()
                && !Urls.filterUrl(opts.url(), options.baseUrl().get(), settings.strategy()).allowed()) {
            settings.onSkipped().accept(new Skipped(opts.url(), Optional.of(opts), SkippedRequestReason.FILTERS));
            return Optional.empty();
        }
        try {
            if (!settings.robots().isAllowed(opts.url())) {
                settings.onSkipped().accept(new Skipped(opts.url(), Optional.of(opts), SkippedRequestReason.ROBOTS_TXT));
                return Optional.empty();
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("robots.txt check failed for " + opts.url(), e);
        }
        if (options.transformRequestFunction().isPresent()) {
            Optional<RequestOptions> transformed = applyTransform(opts, options.transformRequestFunction().get());
            if (transformed.isEmpty()) {
                settings.onSkipped().accept(new Skipped(opts.url(), Optional.of(opts), SkippedRequestReason.TRANSFORM));
                return Optional.empty();
            }
            opts = transformed.get();
        }
        try {
            settings.validator().validate(opts);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("request validation failed for " + opts.url(), e);
        }
        return Optional.of(new Request(opts));
    }

    /** Exclude first, then include (empty include = everything passes). */
    public static boolean matchesPatterns(String url, List<UrlPattern> include, List<UrlPattern> exclude) {
        for (UrlPattern p : exclude) {
            if (p.matches(url)) {
                return false;
            }
        }
        if (include.isEmpty()) {
            return true;
        }
        for (UrlPattern p : include) {
            if (p.matches(url)) {
                return true;
            }
        }
        return false;
    }

    public static Optional<RequestOptions> applyTransform(RequestOptions original, RequestTransform transform) {
        Transform result;
        try {
            result = transform.apply(original);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("transformRequestFunction failed for " + original.url(), e);
        }
        if (result == null || result instanceof Transform.Skip) {
            return Optional.empty();
        }
        if (result instanceof Transform.Unchanged) {
            return Optional.of(original);
        }
        return Optional.of(((Transform.Replace) result).options());
    }

    /**
     * Builds request options from a source: resolves relative URLs against {@code baseUrl} (absolute ones are
     * left untouched), applies {@code userData}/{@code label}/{@code skipNavigation}/{@code sessionId} defaults and
     * the strategy. Empty for unparseable URLs.
     */
    public static Optional<RequestOptions> createRequestOptions(RequestSource source, EnqueueUrlsOptions options, EnqueueStrategy strategy) {
        RequestOptions.Builder b;
        boolean hasOwnUserData;
        switch (source) {
            case RequestSource.Url u -> {
                b = RequestOptions.builder(u.url());
                hasOwnUserData = false;
            }
            case RequestSource.Options o -> {
                b = o.options().toBuilder();
                hasOwnUserData = !o.options().userData().isEmpty();
            }
            case RequestSource.Ready r -> {
                b = fromRequest(r.request());
                hasOwnUserData = !r.request().userData().isEmpty();
            }
            case RequestSource.FromUrlList f -> {
                b = f.shared().toBuilder().url(f.requestsFromUrl());
                hasOwnUserData = !f.shared().userData().isEmpty();
            }
        }
        RequestOptions draft = b.build();
        String url = draft.url();
        Optional<String> absolute = Urls.isAbsolute(url) ? Urls.tryParse(url).map(x -> url)
                : options.baseUrl().flatMap(base -> Urls.tryAbsoluteUrl(url, base));
        if (absolute.isEmpty()) {
            return Optional.empty();
        }
        b.url(absolute.get());
        b.enqueueStrategy(strategy);
        if (!hasOwnUserData && !options.userData().isEmpty()) {
            b.userData(options.userData());
        }
        options.label().ifPresent(b::label);
        if (options.skipNavigation().orElse(false)) {
            b.skipNavigation(true);
        }
        options.sessionId().ifPresent(b::sessionId);
        return Optional.of(b.build());
    }

    private static RequestOptions.Builder fromRequest(Request r) {
        Map<String, Object> userData = new LinkedHashMap<>(r.userData());
        if (!r.internals().isEmpty()) {
            userData.put(RequestInternals.KEY, r.internals().toMap());
        }
        RequestOptions.Builder b = RequestOptions.builder(r.url())
                .uniqueKey(r.uniqueKey())
                .method(r.method())
                .headers(r.headers())
                .userData(userData)
                .noRetry(r.noRetry());
        r.payload().ifPresent(b::payload);
        return b;
    }
}
