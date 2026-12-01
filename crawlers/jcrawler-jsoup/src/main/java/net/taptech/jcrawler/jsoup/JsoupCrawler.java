package net.taptech.jcrawler.jsoup;

import net.taptech.jcrawler.basic.router.Router;
import net.taptech.jcrawler.http.crawler.HttpCrawlerOptions;
import net.taptech.jcrawler.http.crawler.HttpCrawlingContext;
import net.taptech.jcrawler.http.dom.DomCrawler;
import net.taptech.jcrawler.http.dom.DomCrawlingContext;

import java.util.Optional;

/**
 * HTTP crawler whose handlers receive a jsoup {@code Document}: the Java counterpart of Crawlee's CheerioCrawler.
 *
 * <p>Ported from packages/cheerio-crawler/src/internals/cheerio-crawler.ts.
 */
public class JsoupCrawler extends DomCrawler<JsoupParseResult, JsoupCrawlingContext> {

    public JsoupCrawler(HttpCrawlerOptions<JsoupCrawlingContext> options) {
        super(options, new JsoupParser());
    }

    /** Starts the options builder typed for this crawler. */
    public static HttpCrawlerOptions.Builder<JsoupCrawlingContext> optionsBuilder() {
        return HttpCrawlerOptions.builder();
    }

    /** A router typed for this crawler's context. */
    public static Router<JsoupCrawlingContext> createRouter() {
        return Router.create();
    }

    @Override
    protected DomCrawlingContext<JsoupParseResult> createDomContext(HttpCrawlingContext http, Optional<JsoupParseResult> parsed) {
        return new DefaultJsoupCrawlingContext(http, parser(), parsed);
    }
}
