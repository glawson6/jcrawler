package net.taptech.jcrawler.jsoup;

import net.taptech.jcrawler.http.crawler.HttpCrawlingContext;
import net.taptech.jcrawler.http.dom.DomParser;
import net.taptech.jcrawler.utils.html.LinkExtractor;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;
import org.jsoup.select.Elements;

import java.util.List;
import java.util.Optional;

/**
 * Parses the body with jsoup, using the XML parser when the content type mentions XML.
 *
 * <p>Ported from packages/cheerio-crawler/src/internals/cheerio-parser.ts.
 */
public final class JsoupParser implements DomParser<JsoupParseResult> {

    @Override
    public JsoupParseResult parse(HttpCrawlingContext context) {
        boolean xml = context.contentType().type().contains("xml");
        String body = context.body();
        String base = context.request().loadedUrl().orElse(context.request().url());
        Document document = xml ? Jsoup.parse(body, base, Parser.xmlParser()) : Jsoup.parse(body, base);
        return new JsoupParseResult(document, body);
    }

    @Override
    public List<String> extractLinks(JsoupParseResult parsed, String selector, String baseUrl) {
        return LinkExtractor.extractUrls(parsed.document(), selector, baseUrl);
    }

    @Override
    public Elements querySelectorAll(JsoupParseResult parsed, String selector) {
        return parsed.document().select(selector);
    }

    @Override
    public Optional<Element> querySelectorOne(JsoupParseResult parsed, String selector) {
        return Optional.ofNullable(parsed.document().selectFirst(selector));
    }

    @Override
    public Optional<Document> toJsoup(JsoupParseResult parsed) {
        return Optional.of(parsed.document());
    }
}
