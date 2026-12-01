package net.taptech.jcrawler.http;

import net.taptech.jcrawler.request.HttpMethod;

import net.taptech.jcrawler.utils.url.Urls;

import java.net.URI;
import java.util.Objects;
import java.util.Optional;

/**
 * An outgoing HTTP request, independent of the engine that sends it.
 */
public record HttpRequestSpec(URI url, HttpMethod method, HttpHeaders headers, Optional<BodySource> body, RedirectMode redirect) {

    public HttpRequestSpec {
        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(method, "method");
        headers = headers == null ? new HttpHeaders() : headers;
        body = body == null ? Optional.empty() : body;
        redirect = redirect == null ? RedirectMode.FOLLOW : redirect;
    }

    public static Builder builder(URI url) {
        return new Builder(url);
    }

    /** Accepts unencoded URLs (spaces, non-ASCII) the way browsers do. */
    public static Builder builder(String url) {
        return new Builder(URI.create(Urls.encodeLoosely(url)));
    }

    public Builder toBuilder() {
        Builder b = new Builder(url);
        b.method = method;
        b.headers = headers.copy();
        b.body = body.orElse(null);
        b.redirect = redirect;
        return b;
    }

    public static final class Builder {
        private URI url;
        private HttpMethod method = HttpMethod.GET;
        private HttpHeaders headers = new HttpHeaders();
        private BodySource body;
        private RedirectMode redirect = RedirectMode.FOLLOW;

        Builder(URI url) {
            this.url = url;
        }

        public Builder url(URI v) { url = v; return this; }
        public Builder method(HttpMethod v) { method = v; return this; }
        public Builder headers(HttpHeaders v) { headers = v; return this; }
        public Builder header(String name, String value) { headers.set(name, value); return this; }
        public Builder body(BodySource v) { body = v; return this; }
        public Builder body(byte[] v) { body = v == null ? null : BodySource.of(v); return this; }
        public Builder redirect(RedirectMode v) { redirect = v; return this; }

        public HttpRequestSpec build() {
            return new HttpRequestSpec(url, method, headers, Optional.ofNullable(body), redirect);
        }
    }
}
