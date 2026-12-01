package net.taptech.jcrawler.http;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;

/**
 * An HTTP response with a lazily consumed body. The body stream is single-use; {@link #bytes()} buffers
 * it so later calls (and {@link #text}) work repeatedly.
 *
 * <p>Ported from packages/http-client/src/response.ts ({@code ResponseWithUrl}).
 */
public final class HttpResponse implements AutoCloseable {

    private final int status;
    private final String statusText;
    private final HttpHeaders headers;
    private final URI url;
    private InputStream stream;
    private byte[] buffered;
    private boolean consumed;

    public HttpResponse(int status, String statusText, HttpHeaders headers, URI url, InputStream body) {
        this.status = status;
        this.statusText = statusText == null ? "" : statusText;
        this.headers = headers == null ? new HttpHeaders() : headers;
        this.url = Objects.requireNonNull(url, "url");
        // null body for 101/204/205/304 as in the fetch Response
        boolean noBody = status == 101 || status == 204 || status == 205 || status == 304;
        this.stream = noBody || body == null ? new ByteArrayInputStream(new byte[0]) : body;
    }

    public static HttpResponse of(int status, HttpHeaders headers, byte[] body, URI url) {
        return new HttpResponse(status, "", headers, url, new ByteArrayInputStream(body == null ? new byte[0] : body));
    }

    public int status() { return status; }
    public String statusText() { return statusText; }
    public HttpHeaders headers() { return headers; }
    /** Final URL after redirects. */
    public URI url() { return url; }
    public boolean ok() { return status >= 200 && status < 300; }
    public boolean bodyUsed() { return consumed; }

    public Optional<String> contentTypeHeader() {
        return headers.first("content-type");
    }

    /** Single-use body stream (or a replay of the buffered bytes after {@link #bytes()}). */
    public synchronized InputStream bodyStream() {
        if (buffered != null) {
            return new ByteArrayInputStream(buffered);
        }
        if (consumed) {
            throw new IllegalStateException("Response body already consumed");
        }
        consumed = true;
        return stream;
    }

    /** Reads and memoizes the whole body. */
    public synchronized byte[] bytes() {
        if (buffered == null) {
            if (consumed) {
                throw new IllegalStateException("Response body already consumed as a stream");
            }
            consumed = true;
            try (InputStream in = stream) {
                buffered = in.readAllBytes();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return buffered;
    }

    public String text(Charset charset) {
        return new String(bytes(), charset);
    }

    public String text() {
        return text(StandardCharsets.UTF_8);
    }

    /** Replaces the body (used when a client decodes content-encoding or a hook substitutes the response). */
    public HttpResponse withBody(byte[] body) {
        HttpResponse r = new HttpResponse(status, statusText, headers, url, new ByteArrayInputStream(body));
        r.buffered = body;
        r.consumed = true;
        return r;
    }

    @Override
    public synchronized void close() {
        try {
            stream.close();
        } catch (IOException ignored) {
            // best effort
        }
    }

    @Override
    public String toString() {
        return "HttpResponse[" + status + " " + url + "]";
    }
}
