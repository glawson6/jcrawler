package net.taptech.jcrawler.browser.pool;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A browser fingerprint: the navigator/screen values a page should report plus the matching HTTP headers.
 * jcrawler ships curated static profiles instead of Crawlee's generative fingerprint-generator.
 */
public record Fingerprint(
        String browserName,
        String operatingSystem,
        String device,
        String userAgent,
        String platform,
        List<String> languages,
        int screenWidth,
        int screenHeight,
        int viewportWidth,
        int viewportHeight,
        int hardwareConcurrency,
        int deviceMemory,
        Map<String, String> headers,
        Optional<String> vendor) {

    public Fingerprint {
        languages = languages == null || languages.isEmpty() ? List.of("en-US", "en") : List.copyOf(languages);
        headers = headers == null ? Map.of() : Map.copyOf(headers);
        vendor = vendor == null ? Optional.empty() : vendor;
        if (screenWidth <= 0 || screenHeight <= 0) throw new IllegalArgumentException("screen size must be positive");
        if (viewportWidth <= 0 || viewportHeight <= 0) throw new IllegalArgumentException("viewport size must be positive");
    }

    public boolean isChromium() {
        return browserName.equals("chrome") || browserName.equals("edge");
    }
}
