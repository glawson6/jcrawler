package net.taptech.jcrawler.http.reactornetty;

import net.taptech.jcrawler.http.HttpClient;
import net.taptech.jcrawler.http.client.HttpClientEngine;

/**
 * Ported from packages/impit-client (TLS/HTTP2 shaping only).
 *
 * <p>Registers the reactor-netty engine as {@code netty} for {@code --engine netty} and {@code jcrawler.http.engine=netty}.
 */
public final class ReactorNettyHttpClientEngine implements HttpClientEngine {
    @Override
    public String name() {
        return "netty";
    }

    @Override
    public HttpClient create() {
        return new ReactorNettyHttpClient();
    }
}
