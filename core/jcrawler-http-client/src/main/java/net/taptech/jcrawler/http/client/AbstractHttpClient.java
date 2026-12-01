package net.taptech.jcrawler.http.client;

import net.taptech.jcrawler.http.HttpClient;
import net.taptech.jcrawler.http.HttpHeaders;
import net.taptech.jcrawler.http.HttpRequestSpec;
import net.taptech.jcrawler.http.HttpResponse;
import net.taptech.jcrawler.http.RedirectMode;
import net.taptech.jcrawler.http.SendOptions;
import net.taptech.jcrawler.http.cookies.CookieJar;
import net.taptech.jcrawler.http.cookies.InMemoryCookieJar;
import net.taptech.jcrawler.request.HttpMethod;
import net.taptech.jcrawler.session.Session;
import net.taptech.jcrawler.session.SessionFingerprint;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Template client: resolves proxy, cookie jar and fingerprint from the session, applies and stores
 * cookies per hop, and follows redirects manually (max 10). Concrete clients implement only
 * {@link #fetch}.
 *
 * <p>Ported from packages/http-client/src/base-http-client.ts ({@code BaseHttpClient}).
 */
public abstract class AbstractHttpClient implements HttpClient {

    private static final Logger LOG = LoggerFactory.getLogger(AbstractHttpClient.class);
    private static final int MAX_REDIRECTS = 10;
    private static final List<String> CREDENTIAL_HEADERS = List.of("authorization", "proxy-authorization", "cookie");

    /** Performs the raw network call for one hop; must not follow redirects. */
    protected abstract HttpResponse fetch(HttpRequestSpec request, FetchOptions options) throws IOException;

    @Override
    public HttpResponse send(HttpRequestSpec initial, SendOptions options) throws IOException {
        SendOptions o = options == null ? SendOptions.none() : options;
        Optional<Session> session = o.session();
        Optional<String> proxyUrl = o.proxyUrl().or(() -> session.flatMap(Session::proxyInfo).map(p -> p.url()));
        CookieJar jar = o.cookieJar().or(() -> session.map(Session::cookieJar)).orElseGet(InMemoryCookieJar::new);
        Optional<SessionFingerprint> fingerprint = session.flatMap(Session::fingerprint);
        boolean ignoreTls = o.ignoreTlsErrors() || session.flatMap(Session::proxyInfo).map(p -> p.ignoreTlsErrors()).orElse(false);
        Optional<Duration> timeout = o.effectiveTimeout();
        long seed = session.map(s -> (long) s.id().hashCode()).orElse(0L);
        FetchOptions fetchOptions = new FetchOptions(proxyUrl, jar, fingerprint, ignoreTls, timeout, o.cancel(), seed);

        HttpRequestSpec current = initial;
        int redirects = 0;
        while (true) {
            o.cancel().checkpoint();
            HttpRequestSpec hop = applyCookies(current, jar);
            HttpResponse response = fetch(hop, fetchOptions);
            storeCookies(response, jar);
            if (!isRedirect(response)) {
                return response;
            }
            if (initial.redirect() == RedirectMode.MANUAL) {
                return response;
            }
            if (initial.redirect() == RedirectMode.ERROR) {
                response.close();
                throw new IllegalStateException("Unexpected redirect while requesting " + current.url());
            }
            if (redirects++ >= MAX_REDIRECTS) {
                response.close();
                throw new IOException("Too many redirects (" + MAX_REDIRECTS + ") while requesting " + current.url());
            }
            HttpRequestSpec next = buildRedirectRequest(current, response, initial);
            response.close();
            current = next;
        }
    }

    private HttpRequestSpec applyCookies(HttpRequestSpec request, CookieJar jar) {
        HttpRequestSpec.Builder b = request.toBuilder().redirect(RedirectMode.MANUAL);
        try {
            Optional<String> requestCookies = request.headers().first("cookie").filter(s -> !s.isEmpty());
            String cookieString;
            if (requestCookies.isEmpty()) {
                cookieString = jar.getCookieString(request.url());
            } else {
                // Merge header cookies into a copy of the jar so header-only cookies never persist.
                CookieJar merged = jar.copy();
                for (String pair : requestCookies.get().split("; *")) {
                    if (!pair.isEmpty()) {
                        merged.setCookie(pair, request.url());
                    }
                }
                cookieString = merged.getCookieString(request.url());
            }
            if (!cookieString.isEmpty()) {
                b.header("cookie", cookieString);
            }
        } catch (RuntimeException e) {
            LOG.warn("Failed to get cookies for URL \"{}\": {}", request.url(), e.getMessage());
        }
        return b.build();
    }

    private void storeCookies(HttpResponse response, CookieJar jar) {
        for (String header : response.headers().all("set-cookie")) {
            try {
                jar.setCookie(header, response.url());
            } catch (RuntimeException e) {
                LOG.warn("Failed to set cookie for URL \"{}\": {}", response.url(), e.getMessage());
            }
        }
    }

    static boolean isRedirect(HttpResponse response) {
        int s = response.status();
        return s >= 300 && s < 400 && response.headers().first("location").isPresent();
    }

    private HttpRequestSpec buildRedirectRequest(HttpRequestSpec current, HttpResponse response, HttpRequestSpec initial) throws IOException {
        String location = response.headers().first("location").orElseThrow();
        URI base = response.url() != null ? response.url() : current.url();
        URI next = resolveLocation(base, location);
        HttpMethod prev = current.method();
        HttpMethod method = prev;
        HttpRequestSpec.Builder b = HttpRequestSpec.builder(next).redirect(RedirectMode.MANUAL);
        int status = response.status();
        if ((status == 303 && prev != HttpMethod.HEAD) || ((status == 301 || status == 302) && prev == HttpMethod.POST)) {
            method = HttpMethod.GET;
        } else {
            initial.body().ifPresent(b::body);
        }
        b.method(method);
        HttpHeaders headers = current.headers().copy();
        if (!origin(next).equals(origin(current.url()))) {
            for (String h : CREDENTIAL_HEADERS) {
                headers.remove(h);
            }
        }
        if (method == HttpMethod.GET) {
            headers.remove("content-length");
            headers.remove("content-type");
        }
        b.headers(headers);
        return b.build();
    }

    static URI resolveLocation(URI base, String location) throws IOException {
        String loc = location.trim().replace(" ", "%20");
        try {
            return base.resolve(new URI(loc));
        } catch (URISyntaxException e) {
            throw new IOException("Invalid redirect location: " + location, e);
        }
    }

    static String origin(URI uri) {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(java.util.Locale.ROOT);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(java.util.Locale.ROOT);
        int port = uri.getPort();
        if (port < 0) {
            port = "https".equals(scheme) ? 443 : "http".equals(scheme) ? 80 : -1;
        }
        return scheme + "://" + host + ":" + port;
    }
}
