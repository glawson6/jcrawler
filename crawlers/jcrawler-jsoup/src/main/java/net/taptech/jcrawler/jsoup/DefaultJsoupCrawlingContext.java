package net.taptech.jcrawler.jsoup;

import net.taptech.jcrawler.http.crawler.HttpCrawlingContext;
import net.taptech.jcrawler.http.dom.DefaultDomCrawlingContext;
import net.taptech.jcrawler.http.dom.DomParser;

import java.util.Optional;

/** The {@link JsoupCrawlingContext} built by {@link JsoupCrawler}. */
public class DefaultJsoupCrawlingContext extends DefaultDomCrawlingContext<JsoupParseResult> implements JsoupCrawlingContext {
    public DefaultJsoupCrawlingContext(HttpCrawlingContext delegate, DomParser<JsoupParseResult> parser, Optional<JsoupParseResult> parsed) {
        super(delegate, parser, parsed);
    }
}
