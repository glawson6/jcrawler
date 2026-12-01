package net.taptech.jcrawler.request;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Anything that can be added to a request queue: a URL, options, a ready request, or a URL list to download.
 *
 * <p>Ported from packages/core/src/request.ts ({@code Source}).
 */
public sealed interface RequestSource {

    record Url(String url) implements RequestSource {
    }

    record Options(RequestOptions options) implements RequestSource {
    }

    record Ready(Request request) implements RequestSource {
    }

    /** Crawlee's {@code requestsFromUrl}: download a text file and extract URLs with {@code regex}. */
    record FromUrlList(String requestsFromUrl, Optional<Pattern> regex, RequestOptions shared) implements RequestSource {
    }

    static RequestSource of(String url) {
        return new Url(url);
    }

    static RequestSource of(RequestOptions options) {
        return new Options(options);
    }

    static RequestSource of(Request request) {
        return new Ready(request);
    }
}
