package net.taptech.jcrawler.playwright;

import com.microsoft.playwright.Download;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Response;
import com.microsoft.playwright.options.WaitForSelectorState;
import net.taptech.jcrawler.basic.crawler.CrawlingContext;
import net.taptech.jcrawler.browser.DefaultBrowserCrawlingContext;
import net.taptech.jcrawler.browser.pool.PageLease;
import net.taptech.jcrawler.browser.pool.PageOps;
import net.taptech.jcrawler.playwright.utils.BlockRequestsOptions;
import net.taptech.jcrawler.playwright.utils.ClickElementsOptions;
import net.taptech.jcrawler.playwright.utils.CloudflareChallengeOptions;
import net.taptech.jcrawler.playwright.utils.InfiniteScrollOptions;
import net.taptech.jcrawler.playwright.utils.InjectFileOptions;
import net.taptech.jcrawler.playwright.utils.PlaywrightUtils;
import net.taptech.jcrawler.playwright.utils.SaveSnapshotOptions;
import net.taptech.jcrawler.playwright.utils.SaveSnapshotResult;
import net.taptech.jcrawler.request.AddRequestsBatchedResult;
import net.taptech.jcrawler.request.RequestState;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;

/** The {@link PlaywrightCrawlingContext} built by {@link PlaywrightCrawler}. */
public class DefaultPlaywrightCrawlingContext extends DefaultBrowserCrawlingContext<Page, Response> implements PlaywrightCrawlingContext {

    private final PlaywrightCrawler crawler;
    private final List<Download> downloads = new CopyOnWriteArrayList<>();

    public DefaultPlaywrightCrawlingContext(CrawlingContext base, PageLease<Page> lease, PageOps<Page, Response> pageOps, PlaywrightCrawler crawler) {
        super(base, lease, pageOps);
        this.crawler = crawler;
        onPage(() -> {
            lease.page().onDownload(downloads::add);
            return null;
        });
    }

    /** Runs on the worker thread, unwrapping checked exceptions. */
    protected <T> T onPage(Callable<T> body) {
        try {
            return lease().run(body);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    @Override
    public void injectFile(Path file, InjectFileOptions options) {
        onPage(() -> {
            PlaywrightUtils.injectFile(page(), file, options);
            return null;
        });
    }

    @Override
    public void injectJQuery() {
        boolean beforeNavigation = request().state() == RequestState.BEFORE_NAV;
        if (beforeNavigation) {
            log().warn("Using injectJQuery() in preNavigationHooks leads to unstable results. Use it in a postNavigationHook or a requestHandler instead.");
        }
        onPage(() -> {
            PlaywrightUtils.injectJQuery(page(), beforeNavigation);
            return null;
        });
    }

    @Override
    public void blockRequests(BlockRequestsOptions options) {
        onPage(() -> {
            PlaywrightUtils.blockRequests(page(), options);
            return null;
        });
    }

    @Override
    public void waitForSelector(String selector, Optional<Duration> timeout) {
        onPage(() -> {
            Locator locator = page().locator(selector).first();
            locator.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED)
                    .setTimeout(timeout.orElse(DEFAULT_SELECTOR_TIMEOUT).toMillis()));
            return null;
        });
    }

    @Override
    public Document parseWithJsoup(Optional<String> selector, Optional<Duration> timeout) {
        if (selector.isPresent()) {
            waitForSelector(selector.get(), timeout);
        }
        return onPage(() -> PlaywrightUtils.parseWithJsoup(page(), crawler.ignoreShadowRootsOption(), crawler.ignoreIframesOption()));
    }

    @Override
    public Elements querySelectorAll(String selector, Optional<Duration> timeout) {
        Elements matches = parseWithJsoup(Optional.of(selector), timeout).select(selector);
        if (matches.isEmpty()) {
            throw new IllegalStateException("Selector '" + selector + "' not found in the page snapshot.");
        }
        return matches;
    }

    @Override
    public Element querySelectorOne(String selector, Optional<Duration> timeout) {
        return querySelectorAll(selector, timeout).first();
    }

    @Override
    public void infiniteScroll(InfiniteScrollOptions options) {
        onPage(() -> {
            PlaywrightUtils.infiniteScroll(page(), options);
            return null;
        });
    }

    @Override
    public List<Download> listDownloads() {
        return List.copyOf(downloads);
    }

    @Override
    public SaveSnapshotResult saveSnapshot(SaveSnapshotOptions options) {
        return onPage(() -> PlaywrightUtils.saveSnapshot(page(), options, scope()));
    }

    @Override
    public AddRequestsBatchedResult enqueueLinksByClickingElements(ClickElementsOptions options) {
        return onPage(() -> PlaywrightUtils.enqueueLinksByClickingElements(page(), crawler.getRequestManager(), options));
    }

    @Override
    public Optional<Response> handleCloudflareChallenge(CloudflareChallengeOptions options) {
        Optional<Response> current = hasResponse() ? Optional.of(response()) : Optional.empty();
        return onPage(() -> PlaywrightUtils.handleCloudflareChallenge(page(), request().url(), options, current));
    }
}
