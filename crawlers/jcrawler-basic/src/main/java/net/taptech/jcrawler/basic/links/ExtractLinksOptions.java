package net.taptech.jcrawler.basic.links;

import java.util.Optional;

/** Options of {@code extractLinks}: the selector (default {@code a}) and base URL. */
public record ExtractLinksOptions(Optional<String> selector, Optional<String> baseUrl) {
    public ExtractLinksOptions {
        selector = selector == null ? Optional.empty() : selector;
        baseUrl = baseUrl == null ? Optional.empty() : baseUrl;
    }

    public static ExtractLinksOptions defaults() {
        return new ExtractLinksOptions(Optional.empty(), Optional.empty());
    }

    public static ExtractLinksOptions selector(String selector) {
        return new ExtractLinksOptions(Optional.of(selector), Optional.empty());
    }
}
