package net.taptech.jcrawler.utils.fetch;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Result of a {@link UrlFetcher#fetch} call.
 *
 * @param status the HTTP status code
 * @param headers response headers with lower-cased names (multi-valued headers joined with {@code ", "})
 * @param body the response body stream (single use; close the result when done)
 * @param finalUrl the URL after redirects
 */
public record FetchResult(int status, Map<String, String> headers, InputStream body, String finalUrl) implements AutoCloseable {

    public FetchResult {
        Map<String, String> lower = new LinkedHashMap<>();
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                if (entry.getKey() != null) {
                    lower.put(entry.getKey().toLowerCase(Locale.ROOT), entry.getValue());
                }
            }
        }
        headers = Map.copyOf(lower);
        body = body == null ? InputStream.nullInputStream() : body;
    }

    public static FetchResult of(int status, Map<String, String> headers, byte[] body, String finalUrl) {
        return new FetchResult(status, headers, new ByteArrayInputStream(body == null ? new byte[0] : body), finalUrl);
    }

    public static FetchResult of(int status, Map<String, String> headers, String body, String finalUrl) {
        return of(status, headers, body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8), finalUrl);
    }

    public Optional<String> header(String name) {
        return Optional.ofNullable(headers.get(name.toLowerCase(Locale.ROOT)));
    }

    public Optional<String> contentType() {
        return header("content-type");
    }

    public boolean isSuccess() {
        return status >= 200 && status < 300;
    }

    /** Reads the whole body as bytes. */
    public byte[] bytes() {
        try (InputStream in = body) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Reads the whole body as UTF-8 text. */
    public String text() {
        return new String(bytes(), StandardCharsets.UTF_8);
    }

    @Override
    public void close() {
        try {
            body.close();
        } catch (IOException ignored) {
            // nothing to do
        }
    }
}
