package net.taptech.jcrawler.request;

import java.util.Locale;

/** HTTP methods accepted by {@link Request}. */
public enum HttpMethod {
    GET, HEAD, POST, PUT, PATCH, DELETE, OPTIONS, TRACE, CONNECT;

    public static HttpMethod parse(String value) {
        return valueOf(value.trim().toUpperCase(Locale.ROOT));
    }
}
