package net.taptech.jcrawler.basic.crawler;

import net.taptech.jcrawler.core.Json;
import net.taptech.jcrawler.http.BodySource;
import net.taptech.jcrawler.http.HttpClient;
import net.taptech.jcrawler.http.HttpHeaders;
import net.taptech.jcrawler.http.HttpRequestSpec;
import net.taptech.jcrawler.http.RedirectMode;
import net.taptech.jcrawler.http.SendOptions;
import net.taptech.jcrawler.request.HttpMethod;
import net.taptech.jcrawler.request.Request;
import net.taptech.jcrawler.session.Session;
import net.taptech.jcrawler.utils.url.Urls;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;

/**
 * Builds the {@code sendRequest} helper: the crawling request's URL, method, headers and payload, overridden
 * as asked, sent through the crawler's HTTP client with the request's session and cookies.
 *
 * <p>Ported from packages/basic-crawler/src/internals/send-request.ts and
 * packages/utils/src/internals/http-request.ts ({@code processHttpRequestOptions}).
 */
public final class SendRequests {

    private SendRequests() {
    }

    public static SendRequestFunction create(HttpClient httpClient, Request originRequest, Session session) {
        return (overrides, options) -> httpClient.send(buildRequest(originRequest, overrides), buildOptions(session, overrides, options));
    }

    public static HttpRequestSpec buildRequest(Request originRequest, SendRequestOverrides overrides) {
        String url = overrides.url().orElse(originRequest.url());
        if (!overrides.searchParams().isEmpty()) {
            url = Urls.applySearchParams(url, overrides.searchParams());
        }
        HttpMethod method = overrides.method().orElse(originRequest.method());
        HttpHeaders headers = HttpHeaders.of(originRequest.headers());
        overrides.headers().forEach(headers::set);
        BodySource body = null;
        if (overrides.body().isPresent()) {
            body = BodySource.of(overrides.body().get());
        } else if (overrides.form().isPresent()) {
            body = BodySource.of(Urls.applySearchParams("", overrides.form().get()).replaceFirst("^\\?", ""));
            headers.setIfAbsent("content-type", "application/x-www-form-urlencoded");
        } else if (overrides.json().isPresent()) {
            body = BodySource.of(Json.stringify(overrides.json().get()));
            headers.setIfAbsent("content-type", "application/json");
        } else if (originRequest.payload().isPresent() && method != HttpMethod.GET) {
            body = BodySource.of(originRequest.payload().get());
        }
        if (overrides.username().isPresent() || overrides.password().isPresent()) {
            String credentials = overrides.username().orElse("") + ":" + overrides.password().orElse("");
            headers.set("authorization", "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8)));
        }
        RedirectMode redirect = overrides.followRedirect().orElse(true) ? RedirectMode.FOLLOW : RedirectMode.MANUAL;
        return new HttpRequestSpec(URI.create(url), method, headers, Optional.ofNullable(body), redirect);
    }

    public static SendOptions buildOptions(Session session, SendRequestOverrides overrides, SendOptions options) {
        SendOptions.Builder b = SendOptions.builder()
                .session(session)
                .cookieJar(options.cookieJar().or(overrides::cookieJar).orElse(session.cookieJar()))
                .ignoreTlsErrors(options.ignoreTlsErrors())
                .cancel(options.cancel());
        options.proxyUrl().or(overrides::proxyUrl).ifPresent(b::proxyUrl);
        options.timeout().or(overrides::timeout).ifPresent(b::timeout);
        options.budget().ifPresent(b::budget);
        return b.build();
    }

    /** Form-encodes a map (helper for callers building bodies by hand). */
    public static String formEncode(Map<String, String> form) {
        return Urls.applySearchParams("", form).replaceFirst("^\\?", "");
    }
}
