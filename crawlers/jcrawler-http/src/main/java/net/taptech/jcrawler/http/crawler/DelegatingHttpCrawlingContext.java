package net.taptech.jcrawler.http.crawler;

import net.taptech.jcrawler.basic.crawler.DelegatingCrawlingContext;
import net.taptech.jcrawler.http.HttpResponse;
import net.taptech.jcrawler.http.client.ContentType;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.Optional;

/** Base class for contexts that wrap an {@link HttpCrawlingContext} and add members. */
public abstract class DelegatingHttpCrawlingContext extends DelegatingCrawlingContext implements HttpCrawlingContext {

    private final HttpCrawlingContext http;

    protected DelegatingHttpCrawlingContext(HttpCrawlingContext delegate) {
        super(delegate);
        this.http = delegate;
    }

    public HttpCrawlingContext httpDelegate() {
        return http;
    }

    @Override public HttpResponse response() { return http.response(); }
    @Override public void setResponse(HttpResponse response) { http.setResponse(response); }
    @Override public byte[] bodyBytes() { return http.bodyBytes(); }
    @Override public String body() { return http.body(); }
    @Override public ContentType contentType() { return http.contentType(); }
    @Override public Optional<JsonNode> json() { return http.json(); }
    @Override public <T> T json(Class<T> type) { return http.json(type); }
    @Override public Document parseWithJsoup() { return http.parseWithJsoup(); }
    @Override public Document parseWithJsoup(String selector, Optional<Duration> timeout) { return http.parseWithJsoup(selector, timeout); }
    @Override public void waitForSelector(String selector, Optional<Duration> timeout) { http.waitForSelector(selector, timeout); }
    @Override public Elements querySelectorAll(String selector, Optional<Duration> timeout) { return http.querySelectorAll(selector, timeout); }
    @Override public Element querySelectorOne(String selector, Optional<Duration> timeout) { return http.querySelectorOne(selector, timeout); }
}
