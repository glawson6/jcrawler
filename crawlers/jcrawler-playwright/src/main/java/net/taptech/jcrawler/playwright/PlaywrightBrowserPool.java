package net.taptech.jcrawler.playwright;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.Page;
import net.taptech.jcrawler.browser.pool.BrowserPoolOptions;
import net.taptech.jcrawler.browser.pool.DefaultBrowserPool;
import net.taptech.jcrawler.core.CrawlerScope;

import java.util.function.Consumer;

/**
 * Builds a {@link DefaultBrowserPool} driven by one {@link PlaywrightPlugin}.
 *
 * <p>Ported from packages/playwright-crawler/src/internals/playwright-browser-pool.ts.
 */
public final class PlaywrightBrowserPool {

    private PlaywrightBrowserPool() {
    }

    public static DefaultBrowserPool<PlaywrightBrowser, Page, PlaywrightLaunchOptions, Browser.NewPageOptions> create(
            PlaywrightLaunchOptions launch, CrawlerScope scope,
            Consumer<BrowserPoolOptions.Builder<PlaywrightBrowser, Page, PlaywrightLaunchOptions, Browser.NewPageOptions>> customize) {
        PlaywrightPlugin plugin = new PlaywrightPlugin(launch, scope.configuration());
        BrowserPoolOptions.Builder<PlaywrightBrowser, Page, PlaywrightLaunchOptions, Browser.NewPageOptions> builder = BrowserPoolOptions.builder(plugin);
        if (customize != null) {
            customize.accept(builder);
        }
        return new DefaultBrowserPool<>(builder.build(), scope);
    }

    public static DefaultBrowserPool<PlaywrightBrowser, Page, PlaywrightLaunchOptions, Browser.NewPageOptions> create(PlaywrightLaunchOptions launch, CrawlerScope scope) {
        return create(launch, scope, null);
    }

    /** A pool whose "browsers" are connections to one remote browser ({@link PlaywrightPlugin#remote}). */
    public static DefaultBrowserPool<PlaywrightBrowser, Page, PlaywrightLaunchOptions, Browser.NewPageOptions> createRemote(
            PlaywrightRemoteBrowserOptions remote, PlaywrightBrowserType browserType, CrawlerScope scope,
            Consumer<BrowserPoolOptions.Builder<PlaywrightBrowser, Page, PlaywrightLaunchOptions, Browser.NewPageOptions>> customize) {
        PlaywrightPlugin plugin = PlaywrightPlugin.remote(remote, browserType, scope.configuration());
        BrowserPoolOptions.Builder<PlaywrightBrowser, Page, PlaywrightLaunchOptions, Browser.NewPageOptions> builder = BrowserPoolOptions.builder(plugin);
        if (customize != null) {
            customize.accept(builder);
        }
        return new DefaultBrowserPool<>(builder.build(), scope);
    }

    public static DefaultBrowserPool<PlaywrightBrowser, Page, PlaywrightLaunchOptions, Browser.NewPageOptions> createRemote(
            PlaywrightRemoteBrowserOptions remote, CrawlerScope scope) {
        return createRemote(remote, PlaywrightBrowserType.CHROMIUM, scope, null);
    }
}
