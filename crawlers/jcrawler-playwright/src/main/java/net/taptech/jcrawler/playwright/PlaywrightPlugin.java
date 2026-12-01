package net.taptech.jcrawler.playwright;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.Proxy;
import com.microsoft.playwright.options.ViewportSize;
import net.taptech.jcrawler.browser.pool.BrowserController;
import net.taptech.jcrawler.browser.pool.BrowserLaunchException;
import net.taptech.jcrawler.browser.pool.BrowserPlugin;
import net.taptech.jcrawler.browser.pool.BrowserWorker;
import net.taptech.jcrawler.browser.pool.Fingerprint;
import net.taptech.jcrawler.browser.pool.LaunchContext;
import net.taptech.jcrawler.browser.pool.PageOps;
import net.taptech.jcrawler.config.Configuration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Launches Playwright browsers for the pool. The {@link Playwright} driver is created on the browser's worker
 * thread inside {@link #launch}, so every later call on that browser happens on the thread that owns it.
 *
 * <p>Ported from packages/browser-pool/src/playwright/playwright-plugin.ts.
 */
public final class PlaywrightPlugin implements BrowserPlugin<PlaywrightBrowser, com.microsoft.playwright.Page, PlaywrightLaunchOptions, Browser.NewPageOptions> {

    static final String EXTRA_IGNORE_TLS = "ignoreTlsErrors";
    static final String EXTRA_FINGERPRINT_USER_AGENT = "fingerprint.userAgent";
    static final String EXTRA_FINGERPRINT_VIEWPORT = "fingerprint.viewport";
    static final String HIDE_WEBDRIVER_ARG = "--disable-blink-features=AutomationControlled";
    static final String NO_SANDBOX_ARG = "--no-sandbox";

    private static final Logger LOG = LoggerFactory.getLogger(PlaywrightPlugin.class);

    private final PlaywrightLaunchOptions launchOptions;
    private final Configuration configuration;
    private final boolean browserPerProxy;
    private final PlaywrightPageOps pageOps = new PlaywrightPageOps();

    public PlaywrightPlugin(PlaywrightLaunchOptions launchOptions, Configuration configuration) {
        this(launchOptions, configuration, false);
    }

    public PlaywrightPlugin(PlaywrightLaunchOptions launchOptions, Configuration configuration, boolean browserPerProxy) {
        this.launchOptions = launchOptions == null ? PlaywrightLaunchOptions.defaults() : launchOptions;
        this.configuration = configuration == null ? Configuration.defaults() : configuration;
        this.browserPerProxy = browserPerProxy;
    }

    public PlaywrightLaunchOptions launchOptions() {
        return launchOptions;
    }

    public Configuration configuration() {
        return configuration;
    }

    @Override
    public String name() {
        return "PlaywrightPlugin";
    }

    @Override
    public String browserName() {
        return launchOptions.browser().browserName();
    }

    @Override
    public Optional<String> proxyUrl() {
        return launchOptions.proxyUrl();
    }

    @Override
    public boolean useIncognitoPages() {
        return launchOptions.useIncognitoPages();
    }

    @Override
    public Optional<Path> userDataDir() {
        return launchOptions.userDataDir();
    }

    @Override
    public boolean browserPerProxy() {
        return browserPerProxy;
    }

    @Override
    public boolean ignoreProxyCertificate() {
        return false;
    }

    @Override
    public LaunchContext<PlaywrightLaunchOptions> createLaunchContext(String id, Optional<String> proxyUrl, Optional<PlaywrightLaunchOptions> overrides) {
        PlaywrightLaunchOptions effective = overrides.orElse(launchOptions);
        return new LaunchContext<>(id, this, effective, proxyUrl.or(this::proxyUrl), effective.useIncognitoPages(), effective.userDataDir(),
                browserPerProxy, false, false);
    }

    @Override
    public BrowserController<PlaywrightBrowser, com.microsoft.playwright.Page, PlaywrightLaunchOptions, Browser.NewPageOptions> createController() {
        return new PlaywrightController(this);
    }

    @Override
    public PlaywrightBrowser launch(LaunchContext<PlaywrightLaunchOptions> context, BrowserWorker worker) {
        if (!worker.isWorkerThread()) {
            throw new IllegalStateException("PlaywrightPlugin.launch must run on the browser worker thread");
        }
        PlaywrightLaunchOptions options = context.launchOptions();
        Playwright playwright = Playwright.create();
        try {
            BrowserType browserType = options.browser().select(playwright);
            boolean headless = options.resolveHeadless(configuration);
            List<String> args = buildArgs(context, options, headless);
            Optional<Proxy> proxy = context.proxyUrl().map(PlaywrightPlugin::toProxy);
            boolean ignoreTls = options.ignoreHttpsErrors() || Boolean.TRUE.equals(context.extras().get(EXTRA_IGNORE_TLS));
            Optional<Path> executable = options.resolveExecutablePath(configuration);
            if (context.useIncognitoPages()) {
                BrowserType.LaunchOptions lo = new BrowserType.LaunchOptions().setHeadless(headless).setArgs(args);
                if (options.useChrome()) {
                    lo.setChannel("chrome");
                }
                executable.ifPresent(lo::setExecutablePath);
                proxy.ifPresent(lo::setProxy);
                options.timeout().ifPresent(t -> lo.setTimeout(t.toMillis()));
                options.launchOptionsCustomizer().ifPresent(c -> c.accept(lo));
                Browser browser;
                try {
                    browser = browserType.launch(lo);
                } catch (RuntimeException e) {
                    throw augmentedLaunchError(e, executable);
                }
                return PlaywrightBrowser.incognito(playwright, browser);
            }
            BrowserType.LaunchPersistentContextOptions po = new BrowserType.LaunchPersistentContextOptions().setHeadless(headless).setArgs(args);
            if (options.useChrome()) {
                po.setChannel("chrome");
            }
            executable.ifPresent(po::setExecutablePath);
            proxy.ifPresent(po::setProxy);
            options.timeout().ifPresent(t -> po.setTimeout(t.toMillis()));
            if (ignoreTls) {
                po.setIgnoreHTTPSErrors(true);
            }
            Object fpUserAgent = context.extras().get(EXTRA_FINGERPRINT_USER_AGENT);
            Object fpViewport = context.extras().get(EXTRA_FINGERPRINT_VIEWPORT);
            if (fpUserAgent instanceof String ua) {
                po.setUserAgent(ua);
            }
            if (fpViewport instanceof int[] vp && vp.length == 2) {
                po.setViewportSize(vp[0], vp[1]);
            } else {
                po.setViewportSize(options.viewportWidth(), options.viewportHeight());
            }
            options.persistentContextCustomizer().ifPresent(c -> c.accept(po));
            Optional<Path> temporary = Optional.empty();
            Path userDataDir;
            if (context.userDataDir().isPresent()) {
                userDataDir = context.userDataDir().get();
            } else {
                try {
                    userDataDir = Files.createTempDirectory("jcrawler-playwright-" + browserName() + "-");
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                temporary = Optional.of(userDataDir);
            }
            BrowserContext browserContext;
            try {
                browserContext = browserType.launchPersistentContext(userDataDir, po);
            } catch (RuntimeException e) {
                temporary.ifPresent(PlaywrightBrowser::deleteRecursively);
                throw augmentedLaunchError(e, executable);
            }
            String version = browserContext.browser() != null ? browserContext.browser().version() : "unknown";
            return PlaywrightBrowser.persistent(playwright, browserContext, version, temporary);
        } catch (RuntimeException e) {
            try {
                playwright.close();
            } catch (RuntimeException closeError) {
                LOG.debug("Closing Playwright after a failed launch failed: {}", closeError.toString());
            }
            throw e;
        }
    }

    private List<String> buildArgs(LaunchContext<PlaywrightLaunchOptions> context, PlaywrightLaunchOptions options, boolean headless) {
        List<String> args = new ArrayList<>(options.args());
        boolean chromium = isChromiumBased(context);
        if (chromium) {
            int idx = -1;
            for (int i = 0; i < args.size(); i++) {
                if (args.get(i).startsWith("--disable-blink-features=")) {
                    idx = i;
                    break;
                }
            }
            if (idx >= 0) {
                if (!args.get(idx).contains("AutomationControlled")) {
                    args.set(idx, args.get(idx) + ",AutomationControlled");
                }
            } else {
                args.add(HIDE_WEBDRIVER_ARG);
            }
            if (configuration.disableBrowserSandbox() && !args.contains(NO_SANDBOX_ARG)) {
                args.add(NO_SANDBOX_ARG);
            }
            boolean hasUserAgent = args.stream().anyMatch(a -> a.startsWith("--user-agent"));
            if (headless && context.fingerprint().isEmpty() && !hasUserAgent) {
                args.add("--user-agent=" + DEFAULT_USER_AGENT);
            }
        }
        if (options.browser() == PlaywrightBrowserType.WEBKIT) {
            args.removeIf(NO_SANDBOX_ARG::equals);
        }
        return args;
    }

    static Proxy toProxy(String proxyUrl) {
        URI u = URI.create(proxyUrl);
        Proxy proxy = new Proxy(u.getScheme() + "://" + u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : ""));
        if (u.getRawUserInfo() != null) {
            String[] parts = u.getRawUserInfo().split(":", 2);
            proxy.setUsername(URLDecoder.decode(parts[0], StandardCharsets.UTF_8));
            if (parts.length > 1) {
                proxy.setPassword(URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
            }
        }
        return proxy;
    }

    private BrowserLaunchException augmentedLaunchError(RuntimeException cause, Optional<Path> executable) {
        StringBuilder sb = new StringBuilder("Failed to launch browser. Please check the following:");
        executable.ifPresent(p -> sb.append("\n- Check whether the provided executable path \"").append(p).append("\" is correct."));
        sb.append("\n- Try installing the required dependencies by running `jcrawler install-browsers` (https://playwright.dev/java/docs/browsers).");
        sb.append("\n\nThe original error is available as the cause. Below is the error received when trying to launch a browser:\n\n").append(cause.getMessage());
        return new BrowserLaunchException(sb.toString(), cause);
    }

    @Override
    public boolean isChromiumBased(LaunchContext<PlaywrightLaunchOptions> context) {
        return context.launchOptions().browser() == PlaywrightBrowserType.CHROMIUM;
    }

    @Override
    public void applyFingerprintToLaunchOptions(LaunchContext<PlaywrightLaunchOptions> context, Fingerprint fingerprint) {
        context.extras().put(EXTRA_FINGERPRINT_USER_AGENT, fingerprint.userAgent());
        context.extras().put(EXTRA_FINGERPRINT_VIEWPORT, new int[]{fingerprint.viewportWidth(), fingerprint.viewportHeight()});
    }

    @Override
    public Browser.NewPageOptions applyFingerprintToPageOptions(Browser.NewPageOptions pageOptions, Fingerprint fingerprint) {
        Browser.NewPageOptions o = pageOptions == null ? new Browser.NewPageOptions() : pageOptions;
        if (o.userAgent == null) {
            o.setUserAgent(fingerprint.userAgent());
        }
        if (o.viewportSize == null || o.viewportSize.isEmpty()) {
            o.setViewportSize(fingerprint.viewportWidth(), fingerprint.viewportHeight());
        }
        return o;
    }

    @Override
    public Browser.NewPageOptions newPageOptions(Optional<String> proxyUrl, boolean ignoreTlsErrors, Optional<Browser.NewPageOptions> userOptions) {
        Browser.NewPageOptions o = userOptions.orElseGet(Browser.NewPageOptions::new);
        proxyUrl.ifPresent(p -> o.setProxy(toProxy(p)));
        if (ignoreTlsErrors || launchOptions.ignoreHttpsErrors()) {
            o.setIgnoreHTTPSErrors(true);
        }
        if (o.viewportSize == null || o.viewportSize.isEmpty()) {
            o.setViewportSize(new ViewportSize(launchOptions.viewportWidth(), launchOptions.viewportHeight()));
        }
        return o;
    }

    @Override
    public PageOps<com.microsoft.playwright.Page, ?> pageOps() {
        return pageOps;
    }
}
