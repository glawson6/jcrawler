package net.taptech.jcrawler.utils.fetch;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Options of a {@link UrlFetcher#fetch} call.
 *
 * @param proxyUrl an optional proxy URL ({@code http://user:pass@host:port})
 * @param timeout the overall request timeout
 * @param headers extra request headers
 * @param method the HTTP method (default {@code GET})
 */
public record FetchOptions(Optional<String> proxyUrl, Duration timeout, Map<String, String> headers, String method) {

    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

    public FetchOptions {
        proxyUrl = proxyUrl == null ? Optional.empty() : proxyUrl;
        timeout = timeout == null ? DEFAULT_TIMEOUT : timeout;
        headers = headers == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(headers));
        method = method == null || method.isBlank() ? "GET" : method.toUpperCase();
    }

    public static FetchOptions defaults() {
        return new FetchOptions(Optional.empty(), DEFAULT_TIMEOUT, Map.of(), "GET");
    }

    public static FetchOptions get(Duration timeout) {
        return new FetchOptions(Optional.empty(), timeout, Map.of(), "GET");
    }

    public static FetchOptions head(Duration timeout) {
        return new FetchOptions(Optional.empty(), timeout, Map.of(), "HEAD");
    }

    public FetchOptions withProxyUrl(String proxy) {
        return new FetchOptions(Optional.ofNullable(proxy), timeout, headers, method);
    }

    public FetchOptions withTimeout(Duration newTimeout) {
        return new FetchOptions(proxyUrl, newTimeout, headers, method);
    }

    public FetchOptions withHeaders(Map<String, String> newHeaders) {
        return new FetchOptions(proxyUrl, timeout, newHeaders, method);
    }

    public FetchOptions withMethod(String newMethod) {
        return new FetchOptions(proxyUrl, timeout, headers, newMethod);
    }
}
