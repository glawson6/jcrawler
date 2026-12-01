package net.taptech.jcrawler.browser.pool;

import java.nio.file.Path;
import java.util.Optional;

/**
 * Launches browsers of one kind with one automation library. {@code B} browser, {@code P} page, {@code L} launch
 * options, {@code O} new-page (context) options.
 *
 * <p>Ported from packages/browser-pool/src/abstract-classes/browser-plugin.ts.
 */
public interface BrowserPlugin<B, P, L, O> {

    String DEFAULT_USER_AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/107.0.0.0 Safari/537.36";

    /** Plugin name, e.g. {@code PlaywrightPlugin}. */
    String name();

    /** The browser the plugin drives: {@code chromium}, {@code firefox} or {@code webkit}. */
    String browserName();

    Optional<String> proxyUrl();

    boolean useIncognitoPages();

    Optional<Path> userDataDir();

    boolean browserPerProxy();

    boolean ignoreProxyCertificate();

    /** A launch context with the plugin's defaults, overridden by the arguments. */
    LaunchContext<L> createLaunchContext(String id, Optional<String> proxyUrl, Optional<L> launchOptions);

    BrowserController<B, P, L, O> createController();

    /** Launches the browser; always called on the controller's worker thread. */
    B launch(LaunchContext<L> context, BrowserWorker worker) throws Exception;

    boolean isChromiumBased(LaunchContext<L> context);

    /** For persistent contexts: applies the fingerprint's user agent and viewport to the launch options. */
    void applyFingerprintToLaunchOptions(LaunchContext<L> context, Fingerprint fingerprint);

    /** For incognito pages: applies user agent and viewport to the new-page options when not set. */
    O applyFingerprintToPageOptions(O pageOptions, Fingerprint fingerprint);

    /** Options for an incognito page carrying the proxy and TLS settings; {@code null} for persistent contexts. */
    O newPageOptions(Optional<String> proxyUrl, boolean ignoreTlsErrors, Optional<O> userOptions);

    PageOps<P, ?> pageOps();
}
