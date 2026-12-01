package net.taptech.jcrawler.http.dom;

import net.taptech.jcrawler.basic.errors.NavigationSkippedException;
import net.taptech.jcrawler.basic.links.BaseUrlResolver;
import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions;
import net.taptech.jcrawler.basic.links.ExtractLinksOptions;
import net.taptech.jcrawler.http.crawler.DelegatingHttpCrawlingContext;
import net.taptech.jcrawler.http.crawler.HttpCrawlingContext;
import net.taptech.jcrawler.request.AddRequestsBatchedResult;
import net.taptech.jcrawler.request.RequestSource;
import net.taptech.jcrawler.utils.Sleep;
import net.taptech.jcrawler.utils.url.EnqueueStrategy;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;
import org.jsoup.select.Elements;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** The {@link DomCrawlingContext} built by {@link DomCrawler}. */
public class DefaultDomCrawlingContext<P extends DomParseResult> extends DelegatingHttpCrawlingContext implements DomCrawlingContext<P> {

    private static final Duration DEFAULT_SELECTOR_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration POLL = Duration.ofMillis(50);

    private final DomParser<P> parser;
    private final Optional<P> parsed;
    private volatile Document jsoup;

    public DefaultDomCrawlingContext(HttpCrawlingContext delegate, DomParser<P> parser, Optional<P> parsed) {
        super(delegate);
        this.parser = parser;
        this.parsed = parsed;
    }

    public DomParser<P> parser() {
        return parser;
    }

    @Override
    public P parsed() {
        return parsed.orElseThrow(() -> new NavigationSkippedException("The parsed document is not available - `skipNavigation` was used"));
    }

    @Override
    public List<String> extractLinks(ExtractLinksOptions options) {
        String base = options.baseUrl().orElseGet(() -> request().loadedUrl().orElse(request().url()));
        return parser.extractLinks(parsed(), options.selector().orElse("a"), base);
    }

    @Override
    public AddRequestsBatchedResult enqueueLinks(EnqueueUrlsOptions options) {
        Optional<EnqueueStrategy> strategy = Optional.of(options.strategy().orElse(EnqueueStrategy.SAME_HOSTNAME));
        String baseUrl = BaseUrlResolver.resolve(options.strategy(), options.baseUrl(), request().url(), request().loadedUrl());
        List<String> urls = extractLinks(new ExtractLinksOptions(options.selector(), options.baseUrl()));
        EnqueueUrlsOptions effective = options.toBuilder().baseUrl(baseUrl).strategy(strategy.get()).build();
        return addRequests(urls.stream().map(RequestSource::of).toList(), effective);
    }

    private <T> T poll(String selector, Optional<Duration> timeout, Supplier<T> query, Predicate<T> isEmpty) {
        Duration remaining = parser.mutable() ? timeout.orElse(DEFAULT_SELECTOR_TIMEOUT) : Duration.ZERO;
        T result = query.get();
        while (isEmpty.test(result)) {
            if (remaining.isZero() || remaining.isNegative()) {
                throw new IllegalStateException("Selector '" + selector + "' not found.");
            }
            checkCancelled();
            Sleep.duration(POLL);
            remaining = remaining.minus(POLL);
            result = query.get();
        }
        return result;
    }

    @Override
    public Elements querySelectorAll(String selector, Optional<Duration> timeout) {
        return poll(selector, timeout, () -> parser.querySelectorAll(parsed(), selector), Elements::isEmpty);
    }

    @Override
    public Element querySelectorOne(String selector, Optional<Duration> timeout) {
        return poll(selector, timeout, () -> parser.querySelectorOne(parsed(), selector), Optional::isEmpty).orElseThrow();
    }

    @Override
    public void waitForSelector(String selector, Optional<Duration> timeout) {
        querySelectorAll(selector, timeout);
    }

    @Override
    public Document parseWithJsoup() {
        Document doc = jsoup;
        if (doc == null) {
            Optional<Document> fromParser = parser.toJsoup(parsed());
            if (fromParser.isPresent()) {
                doc = fromParser.get();
            } else {
                String base = request().loadedUrl().orElse(request().url());
                boolean xml = contentType().type().contains("xml");
                doc = xml ? Jsoup.parse(parsed().body(), base, Parser.xmlParser()) : Jsoup.parse(parsed().body(), base);
            }
            jsoup = doc;
        }
        return doc;
    }

    @Override
    public Document parseWithJsoup(String selector, Optional<Duration> timeout) {
        if (selector != null) {
            waitForSelector(selector, timeout);
        }
        return parseWithJsoup();
    }
}
