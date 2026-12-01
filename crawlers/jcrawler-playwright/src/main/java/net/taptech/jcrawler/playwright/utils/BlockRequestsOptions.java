package net.taptech.jcrawler.playwright.utils;

import java.util.List;

/** Options of {@link PlaywrightUtils#blockRequests}: URL patterns (substring or {@code *} glob) to block. */
public record BlockRequestsOptions(List<String> urlPatterns, List<String> extraUrlPatterns) {

    public static final List<String> DEFAULT_PATTERNS = List.of(".css", ".jpg", ".jpeg", ".png", ".svg", ".gif", ".woff", ".pdf", ".zip");

    public BlockRequestsOptions {
        urlPatterns = urlPatterns == null ? DEFAULT_PATTERNS : List.copyOf(urlPatterns);
        extraUrlPatterns = extraUrlPatterns == null ? List.of() : List.copyOf(extraUrlPatterns);
    }

    public static BlockRequestsOptions defaults() {
        return new BlockRequestsOptions(null, null);
    }

    public static BlockRequestsOptions extra(String... patterns) {
        return new BlockRequestsOptions(null, List.of(patterns));
    }
}
