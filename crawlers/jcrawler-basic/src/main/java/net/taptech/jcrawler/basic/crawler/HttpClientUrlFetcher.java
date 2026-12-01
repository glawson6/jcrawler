package net.taptech.jcrawler.basic.crawler;

import net.taptech.jcrawler.http.HttpClient;
import net.taptech.jcrawler.http.HttpRequestSpec;
import net.taptech.jcrawler.http.HttpResponse;
import net.taptech.jcrawler.http.SendOptions;
import net.taptech.jcrawler.request.HttpMethod;
import net.taptech.jcrawler.session.Session;
import net.taptech.jcrawler.utils.fetch.FetchOptions;
import net.taptech.jcrawler.utils.fetch.FetchResult;
import net.taptech.jcrawler.utils.fetch.UrlFetcher;

import java.io.IOException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Adapts the crawler's {@link HttpClient} (with a session's fingerprint, cookies and proxy) to the utils
 * {@link UrlFetcher} used by robots.txt and sitemap helpers, so those fetches look like page fetches.
 */
public final class HttpClientUrlFetcher implements UrlFetcher {

    private final HttpClient client;
    private final Optional<Session> session;

    public HttpClientUrlFetcher(HttpClient client, Optional<Session> session) {
        this.client = client;
        this.session = session;
    }

    @Override
    public FetchResult fetch(String url, FetchOptions options) throws IOException {
        HttpRequestSpec.Builder b = HttpRequestSpec.builder(URI.create(url)).method(HttpMethod.parse(options.method()));
        options.headers().forEach(b::header);
        SendOptions.Builder send = SendOptions.builder().timeout(options.timeout());
        session.ifPresent(send::session);
        options.proxyUrl().ifPresent(send::proxyUrl);
        HttpResponse response = client.send(b.build(), send.build());
        Map<String, String> headers = new LinkedHashMap<>();
        response.headers().toMultimap().forEach((k, v) -> headers.put(k, String.join(", ", v)));
        return new FetchResult(response.status(), headers, response.bodyStream(), response.url().toString());
    }
}
