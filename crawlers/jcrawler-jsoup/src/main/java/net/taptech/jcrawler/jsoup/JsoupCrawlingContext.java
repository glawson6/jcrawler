package net.taptech.jcrawler.jsoup;

import net.taptech.jcrawler.http.dom.DomCrawlingContext;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

/**
 * The context of {@link JsoupCrawler}: Crawlee's {@code $} becomes {@link #document()}.
 *
 * <p>Ported from packages/cheerio-crawler/src/internals/cheerio-crawler.ts ({@code CheerioCrawlingContext}).
 */
public interface JsoupCrawlingContext extends DomCrawlingContext<JsoupParseResult> {

    default Document document() {
        return parsed().document();
    }

    default Elements select(String cssQuery) {
        return document().select(cssQuery);
    }

    default Element selectFirst(String cssQuery) {
        return document().selectFirst(cssQuery);
    }

    default String title() {
        return document().title();
    }
}
