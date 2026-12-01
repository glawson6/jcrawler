package net.taptech.jcrawler.http.dom;

import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions;
import net.taptech.jcrawler.basic.links.ExtractLinksOptions;
import net.taptech.jcrawler.http.crawler.HttpCrawlingContext;
import net.taptech.jcrawler.request.AddRequestsBatchedResult;

import java.util.List;

/**
 * The context of a {@link DomCrawler}: the HTTP context plus the parsed document and link helpers.
 *
 * <p>Ported from packages/http-crawler/src/internals/dom-crawler.ts ({@code DOMCrawlingContext}).
 */
public interface DomCrawlingContext<P extends DomParseResult> extends HttpCrawlingContext {

    /** The parsed document; throws {@code NavigationSkippedException} when navigation was skipped. */
    P parsed();

    List<String> extractLinks(ExtractLinksOptions options);

    default List<String> extractLinks() {
        return extractLinks(ExtractLinksOptions.defaults());
    }

    /** Extracts links with the options' selector and enqueues them (default strategy {@code SAME_HOSTNAME}). */
    AddRequestsBatchedResult enqueueLinks(EnqueueUrlsOptions options);

    default AddRequestsBatchedResult enqueueLinks() {
        return enqueueLinks(EnqueueUrlsOptions.defaults());
    }
}
