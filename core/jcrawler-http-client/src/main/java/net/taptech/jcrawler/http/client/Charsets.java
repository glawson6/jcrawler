package net.taptech.jcrawler.http.client;

import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Charset detection for response bodies, following Crawlee's HttpCrawler: a forced encoding wins; HTML
 * and XML without a header charset are sniffed from the first 1024 bytes ({@code <meta charset>} or
 * {@code http-equiv}), then the suggested encoding, then UTF-8; other types use the header, then the
 * suggestion, then UTF-8.
 *
 * <p>Ported from packages/http-crawler/src/internals/http-crawler.ts ({@code _parseHtmlToDom} encoding logic).
 */
public final class Charsets {

    private static final Pattern META_CHARSET = Pattern.compile(
            "<meta[^>]+charset\\s*=\\s*[\"']?\\s*([^\"'\\s;>/]+)", Pattern.CASE_INSENSITIVE);

    private Charsets() {
    }

    /** Looks up a charset by name; empty when unknown or malformed. */
    public static Optional<Charset> lookup(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Charset.forName(name.trim()));
        } catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
            return Optional.empty();
        }
    }

    /** Sniffs a charset declaration from the first bytes of an HTML/XML document. */
    public static Optional<String> sniffHtml(byte[] prefix) {
        if (prefix == null || prefix.length == 0) {
            return Optional.empty();
        }
        int len = Math.min(prefix.length, 1024);
        String head = new String(prefix, 0, len, StandardCharsets.ISO_8859_1);
        Matcher m = META_CHARSET.matcher(head);
        if (m.find()) {
            return Optional.of(m.group(1).trim().toLowerCase(Locale.ROOT));
        }
        return Optional.empty();
    }

    /**
     * Resolves the body charset. Throws {@link IllegalStateException} when the resolved name is not a
     * supported charset (Crawlee: "served with unsupported charset/encoding").
     */
    public static Charset resolve(ContentType contentType, Optional<String> suggest, Optional<String> force, byte[] bodyPrefix, boolean htmlOrXml) {
        String name;
        if (force.isPresent()) {
            name = force.get();
        } else if (htmlOrXml && contentType.charsetName().isEmpty()) {
            name = sniffHtml(bodyPrefix).or(() -> suggest).orElse("utf-8");
        } else {
            name = contentType.charsetName().or(() -> suggest).orElse("utf-8");
        }
        return lookup(name).orElseThrow(() -> new IllegalStateException(
                "Resource with content type " + contentType.type() + " served with unsupported charset/encoding: " + name));
    }
}
