package net.taptech.jcrawler.http.dom;

import net.taptech.jcrawler.http.crawler.HttpCrawlingContext;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.util.List;
import java.util.Optional;

/**
 * Turns an HTTP response into a parsed document and answers selector queries on it. Selections are jsoup-typed:
 * on the JVM the DOM is jsoup, so Crawlee's three parser flavours collapse into one SPI.
 *
 * <p>Ported from packages/http-crawler/src/internals/dom-crawler.ts ({@code DOMParser}).
 */
public interface DomParser<P extends DomParseResult> {

    P parse(HttpCrawlingContext context) throws Exception;

    List<String> extractLinks(P parsed, String selector, String baseUrl);

    Elements querySelectorAll(P parsed, String selector);

    Optional<Element> querySelectorOne(P parsed, String selector);

    /** True when the document can change after parsing (scripted DOMs), enabling polling in {@code waitForSelector}. */
    default boolean mutable() {
        return false;
    }

    /** The jsoup view of the document, when the parser has one. */
    default Optional<Document> toJsoup(P parsed) {
        return Optional.empty();
    }

    default void cleanup(P parsed) throws Exception {
    }
}
