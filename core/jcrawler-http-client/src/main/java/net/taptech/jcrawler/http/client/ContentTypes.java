package net.taptech.jcrawler.http.client;

import net.taptech.jcrawler.http.HttpResponse;

import java.net.URI;
import java.nio.charset.Charset;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Content-type parsing with the same fallbacks as Crawlee's HttpCrawler: the header, else a guess from
 * the URL's extension, else {@code application/octet-stream}.
 *
 * <p>Ported from packages/http-crawler/src/internals/http-crawler.ts ({@code parseContentTypeFromResponse}).
 */
public final class ContentTypes {

    public static final String OCTET_STREAM = "application/octet-stream";

    private static final Map<String, String> EXTENSIONS = Map.ofEntries(
            Map.entry("html", "text/html"), Map.entry("htm", "text/html"), Map.entry("xhtml", "application/xhtml+xml"),
            Map.entry("xml", "application/xml"), Map.entry("rss", "application/rss+xml"), Map.entry("atom", "application/atom+xml"),
            Map.entry("json", "application/json"), Map.entry("txt", "text/plain"), Map.entry("csv", "text/csv"),
            Map.entry("md", "text/markdown"), Map.entry("js", "application/javascript"), Map.entry("css", "text/css"),
            Map.entry("pdf", "application/pdf"), Map.entry("png", "image/png"), Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"), Map.entry("gif", "image/gif"), Map.entry("svg", "image/svg+xml"),
            Map.entry("webp", "image/webp"), Map.entry("ico", "image/x-icon"), Map.entry("zip", "application/zip"),
            Map.entry("gz", "application/gzip"), Map.entry("mp4", "video/mp4"), Map.entry("mp3", "audio/mpeg"),
            Map.entry("woff", "font/woff"), Map.entry("woff2", "font/woff2"));

    private ContentTypes() {
    }

    public static ContentType parse(HttpResponse response) {
        Optional<ContentType> fromHeader = response.contentTypeHeader().flatMap(ContentTypes::parseHeader);
        if (fromHeader.isPresent()) {
            return fromHeader.get();
        }
        return guessFromUrl(response.url()).orElse(ContentType.of(OCTET_STREAM));
    }

    /** Parses a {@code Content-Type} header value; empty when it has no valid type/subtype. */
    public static Optional<ContentType> parseHeader(String header) {
        if (header == null || header.isBlank()) {
            return Optional.empty();
        }
        String[] parts = header.split(";");
        String type = parts[0].trim().toLowerCase(Locale.ROOT);
        if (!type.matches("[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+")) {
            return Optional.empty();
        }
        Optional<String> charsetName = Optional.empty();
        for (int i = 1; i < parts.length; i++) {
            String param = parts[i].trim();
            int eq = param.indexOf('=');
            if (eq > 0 && param.substring(0, eq).trim().equalsIgnoreCase("charset")) {
                String value = param.substring(eq + 1).trim();
                if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                    value = value.substring(1, value.length() - 1);
                }
                if (!value.isEmpty()) {
                    charsetName = Optional.of(value.toLowerCase(Locale.ROOT));
                }
            }
        }
        Optional<Charset> charset = charsetName.flatMap(Charsets::lookup);
        return Optional.of(new ContentType(type, charset, charsetName));
    }

    public static Optional<ContentType> guessFromUrl(URI url) {
        if (url == null || url.getPath() == null) {
            return Optional.empty();
        }
        String path = url.getPath();
        int slash = path.lastIndexOf('/');
        String name = slash >= 0 ? path.substring(slash + 1) : path;
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return Optional.empty();
        }
        String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        return Optional.ofNullable(EXTENSIONS.get(ext)).map(ContentType::of);
    }

    /** Whether {@code type} is in {@code supported}; {@code *}{@code /*} and {@code text/*} style wildcards are honoured. */
    public static boolean isSupported(String type, Set<String> supported) {
        String t = type.toLowerCase(Locale.ROOT);
        for (String s : supported) {
            String sl = s.toLowerCase(Locale.ROOT).trim();
            if (sl.equals("*/*") || sl.equals(t)) {
                return true;
            }
            if (sl.endsWith("/*") && t.startsWith(sl.substring(0, sl.length() - 1))) {
                return true;
            }
        }
        return false;
    }
}
