package net.taptech.jcrawler.browser;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Library-neutral {@code goto} options; the Playwright module maps them onto {@code Page.NavigateOptions}.
 * Pre-navigation hooks may change them.
 */
public final class NavigationOptions {

    public enum WaitUntil { LOAD, DOMCONTENTLOADED, NETWORKIDLE, COMMIT }

    private Duration timeout;
    private WaitUntil waitUntil;
    private String referer;
    private final Map<String, Object> extras = new LinkedHashMap<>();

    public NavigationOptions(Duration timeout) {
        this.timeout = timeout;
    }

    public Duration timeout() { return timeout; }
    public NavigationOptions timeout(Duration v) { timeout = v; return this; }
    public Optional<WaitUntil> waitUntil() { return Optional.ofNullable(waitUntil); }
    public NavigationOptions waitUntil(WaitUntil v) { waitUntil = v; return this; }
    public Optional<String> referer() { return Optional.ofNullable(referer); }
    public NavigationOptions referer(String v) { referer = v; return this; }
    public Map<String, Object> extras() { return extras; }
}
