package net.taptech.jcrawler.playwright;

import com.microsoft.playwright.Download;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Response;
import net.taptech.jcrawler.browser.BrowserCrawlingContext;
import net.taptech.jcrawler.playwright.utils.BlockRequestsOptions;
import net.taptech.jcrawler.playwright.utils.ClickElementsOptions;
import net.taptech.jcrawler.playwright.utils.CloudflareChallengeOptions;
import net.taptech.jcrawler.playwright.utils.InfiniteScrollOptions;
import net.taptech.jcrawler.playwright.utils.InjectFileOptions;
import net.taptech.jcrawler.playwright.utils.SaveSnapshotOptions;
import net.taptech.jcrawler.playwright.utils.SaveSnapshotResult;
import net.taptech.jcrawler.request.AddRequestsBatchedResult;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * The context of {@link PlaywrightCrawler}: the browser context plus Playwright page helpers. Every helper runs
 * its Playwright calls on the browser's worker thread, so it can be called from any thread.
 *
 * <p>Ported from packages/playwright-crawler/src/internals/playwright-crawler.ts ({@code PlaywrightCrawlingContext})
 * and utils/playwright-utils.ts ({@code PlaywrightContextUtils}).
 */
public interface PlaywrightCrawlingContext extends BrowserCrawlingContext<Page, Response> {

    Duration DEFAULT_SELECTOR_TIMEOUT = Duration.ofSeconds(5);

    void injectFile(Path file, InjectFileOptions options);

    default void injectFile(Path file) {
        injectFile(file, InjectFileOptions.defaults());
    }

    /** Injects jQuery; in a pre-navigation hook it survives navigations (and warns), afterwards it does not. */
    void injectJQuery();

    void blockRequests(BlockRequestsOptions options);

    default void blockRequests() {
        blockRequests(BlockRequestsOptions.defaults());
    }

    /** Waits for {@code selector} to be attached (default 5 s). */
    void waitForSelector(String selector, Optional<Duration> timeout);

    default void waitForSelector(String selector) {
        waitForSelector(selector, Optional.empty());
    }

    /** Snapshots the live DOM and parses it with jsoup; waits for {@code selector} first when given. */
    Document parseWithJsoup(Optional<String> selector, Optional<Duration> timeout);

    default Document parseWithJsoup() {
        return parseWithJsoup(Optional.empty(), Optional.empty());
    }

    /** Elements matching {@code selector} in the page snapshot; throws when none match. */
    Elements querySelectorAll(String selector, Optional<Duration> timeout);

    default Elements querySelectorAll(String selector) {
        return querySelectorAll(selector, Optional.empty());
    }

    Element querySelectorOne(String selector, Optional<Duration> timeout);

    default Element querySelectorOne(String selector) {
        return querySelectorOne(selector, Optional.empty());
    }

    void infiniteScroll(InfiniteScrollOptions options);

    default void infiniteScroll() {
        infiniteScroll(InfiniteScrollOptions.defaults());
    }

    /** Downloads the page started so far. */
    List<Download> listDownloads();

    SaveSnapshotResult saveSnapshot(SaveSnapshotOptions options);

    default SaveSnapshotResult saveSnapshot() {
        return saveSnapshot(SaveSnapshotOptions.defaults());
    }

    AddRequestsBatchedResult enqueueLinksByClickingElements(ClickElementsOptions options);

    Optional<Response> handleCloudflareChallenge(CloudflareChallengeOptions options);

    default Optional<Response> handleCloudflareChallenge() {
        return handleCloudflareChallenge(CloudflareChallengeOptions.defaults());
    }
}
