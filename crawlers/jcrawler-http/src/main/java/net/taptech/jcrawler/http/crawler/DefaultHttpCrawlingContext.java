package net.taptech.jcrawler.http.crawler;

import net.taptech.jcrawler.basic.crawler.CrawlingContext;
import net.taptech.jcrawler.basic.crawler.DelegatingCrawlingContext;
import net.taptech.jcrawler.basic.errors.NavigationSkippedException;
import net.taptech.jcrawler.core.Json;
import net.taptech.jcrawler.http.HttpResponse;
import net.taptech.jcrawler.http.client.ContentType;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;
import org.jsoup.select.Elements;
import tools.jackson.databind.JsonNode;

import java.nio.charset.Charset;
import java.time.Duration;
import java.util.Optional;

/**
 * The HTTP context built by {@link HttpCrawler}'s pipeline. Response members are filled in stage by stage; before
 * navigation (or when navigation is skipped) they throw.
 */
public class DefaultHttpCrawlingContext extends DelegatingCrawlingContext implements HttpCrawlingContext {

    private volatile HttpResponse response;
    private volatile byte[] bodyBytes;
    private volatile ContentType contentType;
    private volatile Charset charset;
    private volatile String bodyText;
    private volatile Document document;
    private final boolean navigationSkipped;

    protected DefaultHttpCrawlingContext(CrawlingContext base) {
        super(base);
        this.navigationSkipped = base.request().skipNavigation();
    }

    private <T> T requireNavigation(T value, String member) {
        if (navigationSkipped) {
            throw new NavigationSkippedException("The `" + member + "` property is not available - `skipNavigation` was used");
        }
        if (value == null) {
            throw new IllegalStateException("The `" + member + "` property is not available before navigation finished");
        }
        return value;
    }

    public boolean navigationSkipped() {
        return navigationSkipped;
    }

    /** True once a response has been set (hooks may inspect this). */
    public boolean hasResponse() {
        return response != null;
    }

    @Override
    public HttpResponse response() {
        return requireNavigation(response, "response");
    }

    @Override
    public void setResponse(HttpResponse response) {
        this.response = response;
        this.bodyBytes = null;
        this.bodyText = null;
        this.document = null;
        this.contentType = null;
        this.charset = null;
    }

    /** Called by the crawler once the body has been read and decoded. */
    void setDecodedBody(byte[] bytes, ContentType type, Charset charset) {
        this.bodyBytes = bytes;
        this.contentType = type;
        this.charset = charset;
        this.bodyText = null;
        this.document = null;
    }

    @Override
    public byte[] bodyBytes() {
        return requireNavigation(bodyBytes, "body");
    }

    @Override
    public String body() {
        byte[] bytes = bodyBytes();
        String text = bodyText;
        if (text == null) {
            text = new String(bytes, charset);
            bodyText = text;
        }
        return text;
    }

    @Override
    public ContentType contentType() {
        return requireNavigation(contentType, "contentType");
    }

    @Override
    public Optional<JsonNode> json() {
        ContentType type = contentType();
        if (!type.type().equals(HttpCrawlerOptions.APPLICATION_JSON_MIME_TYPE)) {
            return Optional.empty();
        }
        return Optional.of(Json.parseTree(body()));
    }

    @Override
    public <T> T json(Class<T> target) {
        ContentType type = contentType();
        if (!type.type().equals(HttpCrawlerOptions.APPLICATION_JSON_MIME_TYPE)) {
            throw new IllegalStateException("The response is " + type.type() + ", not application/json");
        }
        return Json.parse(body(), target);
    }

    @Override
    public Document parseWithJsoup() {
        Document doc = document;
        if (doc == null) {
            boolean xml = contentType().type().contains("xml");
            String base = request().loadedUrl().orElse(request().url());
            doc = xml ? Jsoup.parse(body(), base, Parser.xmlParser()) : Jsoup.parse(body(), base);
            document = doc;
        }
        return doc;
    }

    @Override
    public Document parseWithJsoup(String selector, Optional<Duration> timeout) {
        Document doc = parseWithJsoup();
        if (selector != null) {
            waitForSelector(selector, timeout);
        }
        return doc;
    }

    @Override
    public void waitForSelector(String selector, Optional<Duration> timeout) {
        querySelectorAll(selector, timeout);
    }

    @Override
    public Elements querySelectorAll(String selector, Optional<Duration> timeout) {
        Elements matches = parseWithJsoup().select(selector);
        if (matches.isEmpty()) {
            throw new IllegalStateException("Selector '" + selector + "' not found.");
        }
        return matches;
    }

    @Override
    public Element querySelectorOne(String selector, Optional<Duration> timeout) {
        return querySelectorAll(selector, timeout).first();
    }
}
