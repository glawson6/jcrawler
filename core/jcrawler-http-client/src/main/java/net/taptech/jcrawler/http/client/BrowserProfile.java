package net.taptech.jcrawler.http.client;

import java.util.Optional;

/** One entry of the curated browser profile table. */
public record BrowserProfile(
        String browser,
        String family,
        int version,
        String platform,
        String device,
        String userAgent,
        Optional<String> secChUa,
        Optional<String> secChUaPlatform,
        Optional<String> secChUaMobile,
        String acceptLanguage) {

    public boolean isChromium() {
        return "chromium".equals(family);
    }

    public boolean isFirefox() {
        return "firefox".equals(family);
    }

    public boolean isMobile() {
        return "mobile".equals(device);
    }
}
