package net.taptech.jcrawler.http.client;

import net.taptech.jcrawler.core.CancellationToken;
import net.taptech.jcrawler.http.cookies.CookieJar;
import net.taptech.jcrawler.session.SessionFingerprint;

import java.time.Duration;
import java.util.Optional;

/**
 * Per-hop options handed to a concrete client's {@code fetch}.
 *
 * <p>Ported from packages/http-client/src/base-http-client.ts ({@code CustomFetchOptions}).
 */
public record FetchOptions(
        Optional<String> proxyUrl,
        CookieJar cookieJar,
        Optional<SessionFingerprint> fingerprint,
        boolean ignoreTlsErrors,
        Optional<Duration> timeout,
        CancellationToken cancel,
        long seed) {

    public FetchOptions {
        proxyUrl = proxyUrl == null ? Optional.empty() : proxyUrl;
        fingerprint = fingerprint == null ? Optional.empty() : fingerprint;
        timeout = timeout == null ? Optional.empty() : timeout;
        cancel = cancel == null ? CancellationToken.none() : cancel;
    }
}
