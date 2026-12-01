package net.taptech.jcrawler.http.dom;

import net.taptech.jcrawler.basic.crawler.CrawlingContext;
import net.taptech.jcrawler.basic.errors.NavigationSkippedException;
import net.taptech.jcrawler.basic.pipeline.CleanupRegistrar;
import net.taptech.jcrawler.basic.pipeline.ContextPipeline;
import net.taptech.jcrawler.http.crawler.HttpCrawler;
import net.taptech.jcrawler.http.crawler.HttpCrawlerOptions;
import net.taptech.jcrawler.http.crawler.HttpCrawlingContext;

import java.util.Optional;

/**
 * An {@link HttpCrawler} that parses the response with a {@link DomParser} and adds link extraction and selector
 * helpers to the context.
 *
 * <p>Ported from packages/http-crawler/src/internals/dom-crawler.ts.
 */
public class DomCrawler<P extends DomParseResult, C extends DomCrawlingContext<P>> extends HttpCrawler<C> {

    private final DomParser<P> parser;

    protected DomCrawler(HttpCrawlerOptions<C> options, DomParser<P> parser) {
        super(options);
        this.parser = parser;
    }

    public DomParser<P> parser() {
        return parser;
    }

    @Override
    @SuppressWarnings("unchecked")
    protected ContextPipeline<CrawlingContext, C> buildContextPipeline() {
        ContextPipeline<CrawlingContext, DomCrawlingContext<P>> pipeline = buildHttpPipeline().compose(this::parseContent);
        return (ContextPipeline<CrawlingContext, C>) (ContextPipeline<?, ?>) pipeline;
    }

    private DomCrawlingContext<P> parseContent(HttpCrawlingContext http, CleanupRegistrar cleanups) throws Exception {
        Optional<P> parsed;
        if (http.request().skipNavigation()) {
            parsed = Optional.empty();
        } else {
            try {
                P result = parser.parse(http);
                cleanups.register(error -> parser.cleanup(result));
                parsed = Optional.of(result);
            } catch (NavigationSkippedException e) {
                parsed = Optional.empty();
            }
        }
        return createDomContext(http, parsed);
    }

    /** Creates the DOM context; subclasses return their own context type. */
    protected DomCrawlingContext<P> createDomContext(HttpCrawlingContext http, Optional<P> parsed) {
        return new DefaultDomCrawlingContext<>(http, parser, parsed);
    }
}
