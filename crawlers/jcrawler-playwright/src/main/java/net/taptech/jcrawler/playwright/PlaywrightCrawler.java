package net.taptech.jcrawler.playwright;

import com.microsoft.playwright.Download;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.Response;
import com.microsoft.playwright.options.WaitUntilState;
import net.taptech.jcrawler.basic.crawler.CrawlingContext;
import net.taptech.jcrawler.basic.errors.DownloadStartedException;
import net.taptech.jcrawler.basic.router.Router;
import net.taptech.jcrawler.browser.BrowserCrawler;
import net.taptech.jcrawler.browser.BrowserHook;
import net.taptech.jcrawler.browser.DefaultBrowserCrawlingContext;
import net.taptech.jcrawler.browser.NavigationOptions;
import net.taptech.jcrawler.browser.pool.BrowserPool;
import net.taptech.jcrawler.browser.pool.PageLease;
import net.taptech.jcrawler.playwright.utils.CloudflareChallengeOptions;
import net.taptech.jcrawler.playwright.utils.PlaywrightUtils;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Crawls with Playwright browsers. Pages are rendered with JavaScript; handlers get a {@link PlaywrightCrawlingContext}
 * and run on the browser's worker thread.
 *
 * <p>Ported from packages/playwright-crawler/src/internals/playwright-crawler.ts.
 */
public class PlaywrightCrawler extends BrowserCrawler<Page, Response, PlaywrightCrawlingContext> {

    private static final Duration DOWNLOAD_WAIT = Duration.ofSeconds(5);

    private final PlaywrightCrawlerOptions playwrightOptions;

    public PlaywrightCrawler(PlaywrightCrawlerOptions options) {
        super(options.browser());
        this.playwrightOptions = options;
    }

    public static PlaywrightCrawlerOptions.Builder optionsBuilder() {
        return PlaywrightCrawlerOptions.builder();
    }

    public static Router<PlaywrightCrawlingContext> createRouter() {
        return Router.create();
    }

    /** A post-navigation hook that waits out a Cloudflare challenge and installs the resulting response. */
    public static BrowserHook<PlaywrightCrawlingContext> handleCloudflareChallengeHook(CloudflareChallengeOptions options) {
        return ctx -> ctx.handleCloudflareChallenge(options).ifPresent(ctx::setResponse);
    }

    public PlaywrightCrawlerOptions playwrightOptions() {
        return playwrightOptions;
    }

    boolean ignoreShadowRootsOption() {
        return ignoreShadowRoots();
    }

    boolean ignoreIframesOption() {
        return ignoreIframes();
    }

    /** The launch options actually used for owned browsers: headless resolved from the options and configuration. */
    public PlaywrightLaunchOptions effectiveLaunchOptions() {
        PlaywrightLaunchOptions launch = playwrightOptions.launchContext();
        boolean headless = browserOptions().headless().or(launch::headless).orElse(scope.configuration().headless());
        return launch.toBuilder().headless(headless).build();
    }

    @Override
    protected BrowserPool<Page> createBrowserPool() {
        if (playwrightOptions.remoteBrowser().isPresent()) {
            return PlaywrightBrowserPool.createRemote(playwrightOptions.remoteBrowser().get(), playwrightOptions.launchContext().browser(), scope, null);
        }
        return PlaywrightBrowserPool.create(effectiveLaunchOptions(), scope, null);
    }

    @Override
    protected DefaultBrowserCrawlingContext<Page, Response> createBrowserContext(CrawlingContext base, PageLease<Page> lease) {
        return new DefaultPlaywrightCrawlingContext(base, lease, pageOps(), this);
    }

    @Override
    protected Optional<Response> navigationHandler(PlaywrightCrawlingContext context, NavigationOptions gotoOptions) throws Exception {
        Page page = context.page();
        Page.NavigateOptions options = toNavigateOptions(gotoOptions);
        CountDownLatch downloadStarted = new CountDownLatch(1);
        Consumer<Download> onDownload = d -> downloadStarted.countDown();
        page.onDownload(onDownload);
        try {
            return gotoExtended(page, context, options);
        } catch (PlaywrightException error) {
            if (error.getMessage() != null && error.getMessage().contains("Download is starting")) {
                downloadStarted.await(DOWNLOAD_WAIT.toMillis(), TimeUnit.MILLISECONDS);
                DownloadStartedException wrapped = new DownloadStartedException(error.getMessage());
                wrapped.initCause(error);
                throw wrapped;
            }
            throw error;
        } finally {
            page.offDownload(onDownload);
        }
    }

    private Optional<Response> gotoExtended(Page page, PlaywrightCrawlingContext context, Page.NavigateOptions options) {
        try {
            return PlaywrightUtils.gotoExtended(page, context.request(), options);
        } catch (UnsupportedOperationException notPortedYet) {
            // the utils port is not on the class path yet: plain GET navigation
            return Optional.ofNullable(page.navigate(context.request().url(), options));
        }
    }

    static Page.NavigateOptions toNavigateOptions(NavigationOptions gotoOptions) {
        Page.NavigateOptions options = new Page.NavigateOptions().setTimeout(Math.max(1, gotoOptions.timeout().toMillis()));
        gotoOptions.waitUntil().ifPresent(w -> options.setWaitUntil(switch (w) {
            case LOAD -> WaitUntilState.LOAD;
            case DOMCONTENTLOADED -> WaitUntilState.DOMCONTENTLOADED;
            case NETWORKIDLE -> WaitUntilState.NETWORKIDLE;
            case COMMIT -> WaitUntilState.COMMIT;
        }));
        gotoOptions.referer().ifPresent(options::setReferer);
        return options;
    }
}
