package net.taptech.jcrawler.http.crawler;

import net.taptech.jcrawler.basic.crawler.CrawlingContext;
import net.taptech.jcrawler.basic.errors.NavigationSkippedException;
import net.taptech.jcrawler.http.HttpResponse;
import net.taptech.jcrawler.http.client.ContentType;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.Optional;

/**
 * The context handed to {@link HttpCrawler} request handlers: the base {@link CrawlingContext} plus the response,
 * its decoded body and selector helpers backed by jsoup.
 *
 * <p>Every response accessor throws {@link NavigationSkippedException} when the request was created with
 * {@code skipNavigation}. Unlike Crawlee, {@code request().loadedUrl()} then simply stays empty.
 *
 * <p>Ported from packages/http-crawler/src/internals/http-crawler.ts ({@code InternalHttpCrawlingContext}).
 */
public interface HttpCrawlingContext extends CrawlingContext {

    /** The HTTP response (headers, status, final URL). Its body is buffered once {@link #bodyBytes()} is read. */
    HttpResponse response();

    /** Replaces the response (post-navigation hooks use this to override what the handler sees). */
    void setResponse(HttpResponse response);

    /** The raw response bytes. */
    byte[] bodyBytes();

    /** The response body decoded with the resolved charset. */
    String body();

    /** The media type with the charset the body was decoded with. */
    ContentType contentType();

    /** The body parsed as JSON; empty unless the content type is {@code application/json}. */
    Optional<JsonNode> json();

    /** The body parsed as JSON into {@code type}; throws when the content type is not JSON. */
    <T> T json(Class<T> type);

    /** Parses the body with jsoup (XML parser for XML types); the document is cached. */
    Document parseWithJsoup();

    /** Parses the body and waits for {@code selector} to be present (static documents: fails immediately when absent). */
    Document parseWithJsoup(String selector, Optional<Duration> timeout);

    /** Throws when {@code selector} does not match anything. */
    void waitForSelector(String selector, Optional<Duration> timeout);

    default void waitForSelector(String selector) {
        waitForSelector(selector, Optional.empty());
    }

    /** All elements matching {@code selector}; throws when none match. */
    Elements querySelectorAll(String selector, Optional<Duration> timeout);

    default Elements querySelectorAll(String selector) {
        return querySelectorAll(selector, Optional.empty());
    }

    /** The first element matching {@code selector}; throws when none match. */
    Element querySelectorOne(String selector, Optional<Duration> timeout);

    default Element querySelectorOne(String selector) {
        return querySelectorOne(selector, Optional.empty());
    }
}
