package net.taptech.jcrawler.jsoup;

import net.taptech.jcrawler.http.dom.DomParseResult;
import org.jsoup.nodes.Document;

/** The jsoup document and the body text it was parsed from. */
public record JsoupParseResult(Document document, String body) implements DomParseResult {
}
