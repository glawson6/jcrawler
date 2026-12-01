package net.taptech.jcrawler.http;

import java.io.IOException;

/**
 * Engine-independent HTTP client SPI. Implementations handle cookies, redirects and proxies; see
 * {@code AbstractHttpClient}. Crawlers and {@code sendRequest} only ever talk to this interface, so a
 * different engine (reactor-netty, a native TLS bridge) can be dropped in.
 *
 * <p>Ported from packages/types/src/http-client.ts ({@code IHttpClient}).
 */
public interface HttpClient extends AutoCloseable {

    HttpResponse send(HttpRequestSpec request, SendOptions options) throws IOException;

    @Override
    default void close() {
    }
}
