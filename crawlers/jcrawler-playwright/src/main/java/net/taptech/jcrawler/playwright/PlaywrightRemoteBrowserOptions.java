package net.taptech.jcrawler.playwright;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * How to attach to an already running browser instead of launching one: a Playwright server
 * ({@code ws://.../}) or a Chromium DevTools endpoint ({@code http://host:9222} or its {@code ws://} URL).
 * Remote browsers get no fingerprint injection and no proxy (the remote side owns both).
 *
 * <p>Ported from packages/browser-crawler/src/internals/browser-launcher.ts ({@code CrawlerRemoteBrowserOptions})
 * and packages/playwright-crawler/src/internals/playwright-browser-pool.ts ({@code protocol}).
 */
public record PlaywrightRemoteBrowserOptions(
        String wsEndpoint,
        Protocol protocol,
        Map<String, String> headers,
        Optional<Duration> timeout,
        Optional<Duration> slowMo) {

    /** {@code PLAYWRIGHT}: {@code BrowserType.connect}; {@code CDP}: {@code chromium.connectOverCDP}. */
    public enum Protocol { PLAYWRIGHT, CDP }

    public PlaywrightRemoteBrowserOptions {
        if (wsEndpoint == null || wsEndpoint.isBlank()) throw new IllegalArgumentException("wsEndpoint is required");
        protocol = protocol == null ? Protocol.PLAYWRIGHT : protocol;
        headers = headers == null ? Map.of() : Map.copyOf(headers);
        timeout = timeout == null ? Optional.empty() : timeout;
        slowMo = slowMo == null ? Optional.empty() : slowMo;
        if (timeout.isPresent() && !timeout.get().isPositive()) throw new IllegalArgumentException("timeout must be > 0");
        if (slowMo.isPresent() && slowMo.get().isNegative()) throw new IllegalArgumentException("slowMo must be >= 0");
    }

    public static PlaywrightRemoteBrowserOptions playwright(String wsEndpoint) {
        return builder(wsEndpoint).build();
    }

    public static PlaywrightRemoteBrowserOptions cdp(String endpoint) {
        return builder(endpoint).protocol(Protocol.CDP).build();
    }

    public static Builder builder(String wsEndpoint) {
        return new Builder(wsEndpoint);
    }

    public static final class Builder {
        private final String wsEndpoint;
        private Protocol protocol = Protocol.PLAYWRIGHT;
        private final Map<String, String> headers = new LinkedHashMap<>();
        private Duration timeout;
        private Duration slowMo;

        private Builder(String wsEndpoint) { this.wsEndpoint = wsEndpoint; }

        public Builder protocol(Protocol v) { protocol = v; return this; }
        public Builder header(String name, String value) { headers.put(name, value); return this; }
        public Builder headers(Map<String, String> v) { headers.putAll(v); return this; }
        public Builder timeout(Duration v) { timeout = v; return this; }
        public Builder slowMo(Duration v) { slowMo = v; return this; }

        public PlaywrightRemoteBrowserOptions build() {
            return new PlaywrightRemoteBrowserOptions(wsEndpoint, protocol, headers, Optional.ofNullable(timeout), Optional.ofNullable(slowMo));
        }
    }
}
