package net.taptech.jcrawler.browser.pool;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Options of {@link DefaultBrowserPool}. Defaults are Crawlee's. {@code maxOpenPagesPerBrowser} is kept for
 * parity, but because a browser runs one handler at a time, the pool prefers an idle browser (or a new one) over
 * stacking pages onto a busy browser.
 *
 * <p>Ported from packages/browser-pool/src/browser-pool.ts ({@code BrowserPoolOptions}, {@code BrowserPoolHooks}).
 */
public record BrowserPoolOptions<B, P, L, O>(
        List<BrowserPlugin<B, P, L, O>> plugins,
        int maxOpenPagesPerBrowser,
        int maxOpenBrowsers,
        int retireBrowserAfterPageCount,
        Duration operationTimeout,
        Duration closeInactiveBrowserAfter,
        Duration retireInactiveBrowserAfter,
        List<PreLaunchHook<L>> preLaunchHooks,
        List<ControllerHook<B, P, L, O>> postLaunchHooks,
        List<PrePageCreateHook<B, P, L, O>> prePageCreateHooks,
        List<PageHook<B, P, L, O>> postPageCreateHooks,
        List<PageHook<B, P, L, O>> prePageCloseHooks,
        List<ControllerHook<B, P, L, O>> postPageCloseHooks,
        boolean useFingerprints,
        Optional<FingerprintProvider> fingerprintProvider,
        boolean useFingerprintCache,
        int fingerprintCacheSize) {

    public BrowserPoolOptions {
        if (plugins == null || plugins.isEmpty()) throw new IllegalArgumentException("Expected a non-empty list of browser plugins");
        plugins = List.copyOf(plugins);
        if (maxOpenPagesPerBrowser < 1) throw new IllegalArgumentException("maxOpenPagesPerBrowser must be >= 1");
        if (maxOpenBrowsers < 1) throw new IllegalArgumentException("maxOpenBrowsers must be >= 1");
        if (retireBrowserAfterPageCount < 1) throw new IllegalArgumentException("retireBrowserAfterPageCount must be >= 1");
        if (operationTimeout == null || !operationTimeout.isPositive()) throw new IllegalArgumentException("operationTimeout must be > 0");
        if (closeInactiveBrowserAfter == null || !closeInactiveBrowserAfter.isPositive()) throw new IllegalArgumentException("closeInactiveBrowserAfter must be > 0");
        if (retireInactiveBrowserAfter == null || !retireInactiveBrowserAfter.isPositive()) throw new IllegalArgumentException("retireInactiveBrowserAfter must be > 0");
        preLaunchHooks = preLaunchHooks == null ? List.of() : List.copyOf(preLaunchHooks);
        postLaunchHooks = postLaunchHooks == null ? List.of() : List.copyOf(postLaunchHooks);
        prePageCreateHooks = prePageCreateHooks == null ? List.of() : List.copyOf(prePageCreateHooks);
        postPageCreateHooks = postPageCreateHooks == null ? List.of() : List.copyOf(postPageCreateHooks);
        prePageCloseHooks = prePageCloseHooks == null ? List.of() : List.copyOf(prePageCloseHooks);
        postPageCloseHooks = postPageCloseHooks == null ? List.of() : List.copyOf(postPageCloseHooks);
        fingerprintProvider = fingerprintProvider == null ? Optional.empty() : fingerprintProvider;
        if (fingerprintCacheSize < 1) throw new IllegalArgumentException("fingerprintCacheSize must be >= 1");
    }

    @FunctionalInterface
    public interface PreLaunchHook<L> {
        void run(String pageId, LaunchContext<L> context) throws Exception;
    }

    @FunctionalInterface
    public interface ControllerHook<B, P, L, O> {
        void run(String pageId, BrowserController<B, P, L, O> controller) throws Exception;
    }

    /** Receives the mutable page options holder so hooks can replace them. */
    @FunctionalInterface
    public interface PrePageCreateHook<B, P, L, O> {
        Optional<O> run(String pageId, BrowserController<B, P, L, O> controller, Optional<O> pageOptions) throws Exception;
    }

    @FunctionalInterface
    public interface PageHook<B, P, L, O> {
        void run(P page, BrowserController<B, P, L, O> controller) throws Exception;
    }

    public static <B, P, L, O> Builder<B, P, L, O> builder(BrowserPlugin<B, P, L, O> plugin) {
        return new Builder<B, P, L, O>().plugin(plugin);
    }

    public static final class Builder<B, P, L, O> {
        private final List<BrowserPlugin<B, P, L, O>> plugins = new ArrayList<>();
        private int maxOpenPagesPerBrowser = 20;
        private int maxOpenBrowsers = Integer.MAX_VALUE;
        private int retireBrowserAfterPageCount = 100;
        private Duration operationTimeout = Duration.ofSeconds(15);
        private Duration closeInactiveBrowserAfter = Duration.ofSeconds(300);
        private Duration retireInactiveBrowserAfter = Duration.ofSeconds(10);
        private final List<PreLaunchHook<L>> preLaunchHooks = new ArrayList<>();
        private final List<ControllerHook<B, P, L, O>> postLaunchHooks = new ArrayList<>();
        private final List<PrePageCreateHook<B, P, L, O>> prePageCreateHooks = new ArrayList<>();
        private final List<PageHook<B, P, L, O>> postPageCreateHooks = new ArrayList<>();
        private final List<PageHook<B, P, L, O>> prePageCloseHooks = new ArrayList<>();
        private final List<ControllerHook<B, P, L, O>> postPageCloseHooks = new ArrayList<>();
        private boolean useFingerprints = true;
        private FingerprintProvider fingerprintProvider;
        private boolean useFingerprintCache = true;
        private int fingerprintCacheSize = 10_000;

        public Builder<B, P, L, O> plugin(BrowserPlugin<B, P, L, O> v) { plugins.add(v); return this; }
        public Builder<B, P, L, O> maxOpenPagesPerBrowser(int v) { maxOpenPagesPerBrowser = v; return this; }
        public Builder<B, P, L, O> maxOpenBrowsers(int v) { maxOpenBrowsers = v; return this; }
        public Builder<B, P, L, O> retireBrowserAfterPageCount(int v) { retireBrowserAfterPageCount = v; return this; }
        public Builder<B, P, L, O> operationTimeout(Duration v) { operationTimeout = v; return this; }
        public Builder<B, P, L, O> closeInactiveBrowserAfter(Duration v) { closeInactiveBrowserAfter = v; return this; }
        public Builder<B, P, L, O> retireInactiveBrowserAfter(Duration v) { retireInactiveBrowserAfter = v; return this; }
        public Builder<B, P, L, O> preLaunchHook(PreLaunchHook<L> v) { preLaunchHooks.add(v); return this; }
        public Builder<B, P, L, O> postLaunchHook(ControllerHook<B, P, L, O> v) { postLaunchHooks.add(v); return this; }
        public Builder<B, P, L, O> prePageCreateHook(PrePageCreateHook<B, P, L, O> v) { prePageCreateHooks.add(v); return this; }
        public Builder<B, P, L, O> postPageCreateHook(PageHook<B, P, L, O> v) { postPageCreateHooks.add(v); return this; }
        public Builder<B, P, L, O> prePageCloseHook(PageHook<B, P, L, O> v) { prePageCloseHooks.add(v); return this; }
        public Builder<B, P, L, O> postPageCloseHook(ControllerHook<B, P, L, O> v) { postPageCloseHooks.add(v); return this; }
        public Builder<B, P, L, O> useFingerprints(boolean v) { useFingerprints = v; return this; }
        public Builder<B, P, L, O> fingerprintProvider(FingerprintProvider v) { fingerprintProvider = v; return this; }
        public Builder<B, P, L, O> useFingerprintCache(boolean v) { useFingerprintCache = v; return this; }
        public Builder<B, P, L, O> fingerprintCacheSize(int v) { fingerprintCacheSize = v; return this; }

        public BrowserPoolOptions<B, P, L, O> build() {
            return new BrowserPoolOptions<>(plugins, maxOpenPagesPerBrowser, maxOpenBrowsers, retireBrowserAfterPageCount, operationTimeout,
                    closeInactiveBrowserAfter, retireInactiveBrowserAfter, preLaunchHooks, postLaunchHooks, prePageCreateHooks, postPageCreateHooks,
                    prePageCloseHooks, postPageCloseHooks, useFingerprints, Optional.ofNullable(fingerprintProvider), useFingerprintCache, fingerprintCacheSize);
        }
    }
}
