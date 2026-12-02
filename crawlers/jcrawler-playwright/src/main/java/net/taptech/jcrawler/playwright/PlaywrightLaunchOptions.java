package net.taptech.jcrawler.playwright;

import com.microsoft.playwright.BrowserType;
import net.taptech.jcrawler.config.Configuration;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * How a Playwright browser is launched: browser type, headless, channel, executable, persistent profile vs
 * incognito pages, args, proxy and TLS settings (including {@code ignoreProxyCertificate}), plus escape-hatch customizers
 * for the raw Playwright options.
 *
 * <p>Ported from packages/playwright-crawler/src/internals/playwright-launcher.ts ({@code PlaywrightLaunchContext}).
 */
public record PlaywrightLaunchOptions(
        PlaywrightBrowserType browser,
        Optional<Boolean> headless,
        boolean useChrome,
        Optional<Path> executablePath,
        boolean useIncognitoPages,
        Optional<Path> userDataDir,
        List<String> args,
        Optional<String> proxyUrl,
        boolean ignoreHttpsErrors,
        boolean ignoreProxyCertificate,
        Optional<int[]> viewport,
        Optional<Consumer<BrowserType.LaunchOptions>> launchOptionsCustomizer,
        Optional<Consumer<BrowserType.LaunchPersistentContextOptions>> persistentContextCustomizer,
        Optional<Duration> timeout) {

    public static final int DEFAULT_VIEWPORT_WIDTH = 1366;
    public static final int DEFAULT_VIEWPORT_HEIGHT = 768;

    public PlaywrightLaunchOptions {
        browser = browser == null ? PlaywrightBrowserType.CHROMIUM : browser;
        headless = headless == null ? Optional.empty() : headless;
        executablePath = executablePath == null ? Optional.empty() : executablePath;
        userDataDir = userDataDir == null ? Optional.empty() : userDataDir;
        args = args == null ? List.of() : List.copyOf(args);
        proxyUrl = proxyUrl == null ? Optional.empty() : proxyUrl;
        viewport = viewport == null ? Optional.empty() : viewport;
        if (viewport.isPresent() && (viewport.get().length != 2 || viewport.get()[0] <= 0 || viewport.get()[1] <= 0)) {
            throw new IllegalArgumentException("viewport must be [width, height] with positive values");
        }
        launchOptionsCustomizer = launchOptionsCustomizer == null ? Optional.empty() : launchOptionsCustomizer;
        persistentContextCustomizer = persistentContextCustomizer == null ? Optional.empty() : persistentContextCustomizer;
        timeout = timeout == null ? Optional.empty() : timeout;
        if (timeout.isPresent() && !timeout.get().isPositive()) {
            throw new IllegalArgumentException("timeout must be > 0");
        }
    }

    public static PlaywrightLaunchOptions defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public Builder toBuilder() {
        Builder b = new Builder().browser(browser).useChrome(useChrome).useIncognitoPages(useIncognitoPages).args(args)
                .ignoreHttpsErrors(ignoreHttpsErrors).ignoreProxyCertificate(ignoreProxyCertificate);
        headless.ifPresent(b::headless);
        executablePath.ifPresent(b::executablePath);
        userDataDir.ifPresent(b::userDataDir);
        proxyUrl.ifPresent(b::proxyUrl);
        viewport.ifPresent(v -> b.viewport(v[0], v[1]));
        launchOptionsCustomizer.ifPresent(b::launchOptionsCustomizer);
        persistentContextCustomizer.ifPresent(b::persistentContextCustomizer);
        timeout.ifPresent(b::timeout);
        return b;
    }

    /** Headless as configured here, else from the {@link Configuration} ({@code CRAWLEE_HEADLESS}). */
    public boolean resolveHeadless(Configuration configuration) {
        return headless.orElse(configuration.headless());
    }

    /**
     * The executable to launch: explicit path, else none when {@code useChrome} (the channel decides), else the
     * image's default browser path when configured.
     *
     * <p>Ported from {@code getDefaultExecutablePath} in playwright-launcher.ts.
     */
    public Optional<Path> resolveExecutablePath(Configuration configuration) {
        if (executablePath.isPresent()) {
            return executablePath;
        }
        if (useChrome) {
            return configuration.chromeExecutablePath();
        }
        return configuration.defaultBrowserPath();
    }

    public int viewportWidth() {
        return viewport.map(v -> v[0]).orElse(DEFAULT_VIEWPORT_WIDTH);
    }

    public int viewportHeight() {
        return viewport.map(v -> v[1]).orElse(DEFAULT_VIEWPORT_HEIGHT);
    }

    public static final class Builder {
        private PlaywrightBrowserType browser = PlaywrightBrowserType.CHROMIUM;
        private Boolean headless;
        private boolean useChrome;
        private Path executablePath;
        private boolean useIncognitoPages;
        private Path userDataDir;
        private final List<String> args = new ArrayList<>();
        private String proxyUrl;
        private boolean ignoreHttpsErrors;
        private boolean ignoreProxyCertificate;
        private int[] viewport;
        private Consumer<BrowserType.LaunchOptions> launchOptionsCustomizer;
        private Consumer<BrowserType.LaunchPersistentContextOptions> persistentContextCustomizer;
        private Duration timeout;

        public Builder browser(PlaywrightBrowserType v) { browser = v; return this; }
        public Builder headless(Boolean v) { headless = v; return this; }
        public Builder useChrome(boolean v) { useChrome = v; return this; }
        public Builder executablePath(Path v) { executablePath = v; return this; }
        public Builder useIncognitoPages(boolean v) { useIncognitoPages = v; return this; }
        public Builder userDataDir(Path v) { userDataDir = v; return this; }
        public Builder args(List<String> v) { args.addAll(v); return this; }
        public Builder arg(String v) { args.add(v); return this; }
        public Builder proxyUrl(String v) { proxyUrl = v; return this; }
        public Builder ignoreHttpsErrors(boolean v) { ignoreHttpsErrors = v; return this; }
        /** Reach the upstream proxy through a local forwarder that skips the proxy's TLS certificate check (Crawlee's {@code ignoreProxyCertificate}). */
        public Builder ignoreProxyCertificate(boolean v) { ignoreProxyCertificate = v; return this; }
        public Builder viewport(int width, int height) { viewport = new int[]{width, height}; return this; }
        public Builder launchOptionsCustomizer(Consumer<BrowserType.LaunchOptions> v) { launchOptionsCustomizer = v; return this; }
        public Builder persistentContextCustomizer(Consumer<BrowserType.LaunchPersistentContextOptions> v) { persistentContextCustomizer = v; return this; }
        public Builder timeout(Duration v) { timeout = v; return this; }

        public PlaywrightLaunchOptions build() {
            return new PlaywrightLaunchOptions(browser, Optional.ofNullable(headless), useChrome, Optional.ofNullable(executablePath), useIncognitoPages,
                    Optional.ofNullable(userDataDir), args, Optional.ofNullable(proxyUrl), ignoreHttpsErrors, ignoreProxyCertificate, Optional.ofNullable(viewport),
                    Optional.ofNullable(launchOptionsCustomizer), Optional.ofNullable(persistentContextCustomizer), Optional.ofNullable(timeout));
        }
    }
}
