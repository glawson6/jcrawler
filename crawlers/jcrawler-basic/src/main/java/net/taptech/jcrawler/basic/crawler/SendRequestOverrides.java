package net.taptech.jcrawler.basic.crawler;

import net.taptech.jcrawler.http.cookies.CookieJar;
import net.taptech.jcrawler.request.HttpMethod;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Overrides accepted by {@code context.sendRequest()}: at most one of {@code body}, {@code form}, {@code json}.
 *
 * <p>Ported from packages/utils/src/internals/http-request.ts ({@code HttpRequestOptions}).
 */
public record SendRequestOverrides(
        Optional<String> url,
        Optional<HttpMethod> method,
        Map<String, String> headers,
        Optional<byte[]> body,
        Optional<Map<String, String>> form,
        Optional<Object> json,
        Map<String, String> searchParams,
        Optional<String> username,
        Optional<String> password,
        Optional<Boolean> followRedirect,
        Optional<Duration> timeout,
        Optional<String> proxyUrl,
        Optional<CookieJar> cookieJar) {

    public SendRequestOverrides {
        int bodies = (body.isPresent() ? 1 : 0) + (form.isPresent() ? 1 : 0) + (json.isPresent() ? 1 : 0);
        if (bodies > 1) {
            throw new IllegalArgumentException("Only one of 'body', 'form' or 'json' can be set");
        }
        headers = headers == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(headers));
        searchParams = searchParams == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(searchParams));
    }

    public static SendRequestOverrides none() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private String url;
        private HttpMethod method;
        private final Map<String, String> headers = new LinkedHashMap<>();
        private byte[] body;
        private Map<String, String> form;
        private Object json;
        private final Map<String, String> searchParams = new LinkedHashMap<>();
        private String username;
        private String password;
        private Boolean followRedirect;
        private Duration timeout;
        private String proxyUrl;
        private CookieJar cookieJar;

        public Builder url(String v) { url = v; return this; }
        public Builder method(HttpMethod v) { method = v; return this; }
        public Builder header(String n, String v) { headers.put(n, v); return this; }
        public Builder headers(Map<String, String> v) { headers.putAll(v); return this; }
        public Builder body(byte[] v) { body = v; return this; }
        public Builder body(String v) { body = v == null ? null : v.getBytes(java.nio.charset.StandardCharsets.UTF_8); return this; }
        public Builder form(Map<String, String> v) { form = v; return this; }
        public Builder json(Object v) { json = v; return this; }
        public Builder searchParam(String n, String v) { searchParams.put(n, v); return this; }
        public Builder username(String v) { username = v; return this; }
        public Builder password(String v) { password = v; return this; }
        public Builder followRedirect(Boolean v) { followRedirect = v; return this; }
        public Builder timeout(Duration v) { timeout = v; return this; }
        public Builder proxyUrl(String v) { proxyUrl = v; return this; }
        public Builder cookieJar(CookieJar v) { cookieJar = v; return this; }

        public SendRequestOverrides build() {
            return new SendRequestOverrides(Optional.ofNullable(url), Optional.ofNullable(method), headers, Optional.ofNullable(body),
                    Optional.ofNullable(form), Optional.ofNullable(json), searchParams, Optional.ofNullable(username),
                    Optional.ofNullable(password), Optional.ofNullable(followRedirect), Optional.ofNullable(timeout),
                    Optional.ofNullable(proxyUrl), Optional.ofNullable(cookieJar));
        }
    }
}
