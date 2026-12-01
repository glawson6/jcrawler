package net.taptech.jcrawler.http.client;

import java.nio.charset.Charset;
import java.util.Locale;
import java.util.Optional;

/** A parsed media type with its optional charset parameter. */
public record ContentType(String type, Optional<Charset> charset, Optional<String> charsetName) {

    public ContentType {
        type = type == null ? "application/octet-stream" : type.trim().toLowerCase(Locale.ROOT);
        charset = charset == null ? Optional.empty() : charset;
        charsetName = charsetName == null ? Optional.empty() : charsetName;
    }

    public static ContentType of(String type) {
        return new ContentType(type, Optional.empty(), Optional.empty());
    }

    public static ContentType of(String type, Charset charset) {
        return new ContentType(type, Optional.of(charset), Optional.of(charset.name().toLowerCase(Locale.ROOT)));
    }

    public boolean isHtmlOrXml() {
        return type.equals("text/html") || type.equals("application/xhtml+xml") || type.equals("text/xml")
                || type.equals("application/xml") || type.endsWith("+xml");
    }

    public boolean isJson() {
        return type.equals("application/json") || type.endsWith("+json");
    }

    public boolean isText() {
        return type.startsWith("text/") || isJson() || isHtmlOrXml() || type.equals("application/javascript");
    }
}
