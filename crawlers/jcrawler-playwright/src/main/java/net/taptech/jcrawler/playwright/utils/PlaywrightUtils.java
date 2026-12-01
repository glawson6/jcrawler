package net.taptech.jcrawler.playwright.utils;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.microsoft.playwright.CDPSession;
import com.microsoft.playwright.ElementHandle;
import com.microsoft.playwright.Frame;
import com.microsoft.playwright.JSHandle;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Response;
import com.microsoft.playwright.Route;
import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.core.Log;
import net.taptech.jcrawler.errors.SessionException;
import net.taptech.jcrawler.request.AddRequestsBatchedResult;
import net.taptech.jcrawler.request.HttpMethod;
import net.taptech.jcrawler.request.Request;
import net.taptech.jcrawler.request.RequestManager;
import net.taptech.jcrawler.storage.KeyValueStore;
import net.taptech.jcrawler.storage.RecordOptions;
import net.taptech.jcrawler.storage.StorageIdentifier;
import net.taptech.jcrawler.utils.LruCache;
import net.taptech.jcrawler.utils.html.PageSnapshotScripts;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Static page utilities; every method expects to run on the page's browser worker thread. Waits are done with
 * {@code page.waitForTimeout} so Playwright keeps dispatching events while waiting.
 *
 * <p>Ported from packages/playwright-crawler/src/internals/utils/playwright-utils.ts and
 * enqueue-links/click-elements.ts.
 */
public final class PlaywrightUtils {

    private static final Logger LOG = LoggerFactory.getLogger(PlaywrightUtils.class);
    private static final int MAX_INJECT_FILE_CACHE_SIZE = 10;
    private static final String JQUERY_RESOURCE = "/net/taptech/jcrawler/playwright/utils/jquery-3.7.1.min.js";
    private static final LruCache<Path, String> INJECTED_FILES = new LruCache<>(MAX_INJECT_FILE_CACHE_SIZE);
    private static volatile String jquery;

    private PlaywrightUtils() {
    }

    /** Injects a JavaScript file into the page, optionally after every navigation too. */
    public static void injectFile(Page page, Path file, InjectFileOptions options) {
        String contents = INJECTED_FILES.get(file).orElseGet(() -> {
            try {
                String read = Files.readString(file, StandardCharsets.UTF_8);
                INJECTED_FILES.put(file, read);
                return read;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        injectScript(page, contents, options.surviveNavigations());
    }

    /** Injects the bundled jQuery (as {@code window.jQuery}/{@code $} only when the page has none). */
    public static void injectJQuery(Page page, boolean surviveNavigations) {
        // An IIFE keeps the guard an expression, which is what `page.evaluate(String)` expects.
        String guarded = "(() => { if (typeof window.jQuery === 'undefined') {\n" + jquerySource() + "\n} })()";
        injectScript(page, guarded, surviveNavigations);
    }

    private static void injectScript(Page page, String contents, boolean surviveNavigations) {
        if (surviveNavigations) {
            // Like Crawlee, re-evaluate after every navigation. (An init script would run before the document exists,
            // which libraries such as jQuery do not survive.)
            page.onFrameNavigated(frame -> {
                try {
                    page.evaluate(contents);
                } catch (RuntimeException e) {
                    LOG.warn("An error occurred during the script injection! {}", e.toString());
                }
            });
        }
        page.evaluate(contents);
    }

    static String jquerySource() {
        String js = jquery;
        if (js == null) {
            try (InputStream in = PlaywrightUtils.class.getResourceAsStream(JQUERY_RESOURCE)) {
                if (in == null) {
                    throw new IllegalStateException("Missing resource " + JQUERY_RESOURCE);
                }
                js = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            jquery = js;
        }
        return js;
    }

    /** Blocks requests whose URL matches the patterns (Chromium only; warns once elsewhere). */
    public static void blockRequests(Page page, BlockRequestsOptions options) {
        List<String> patterns = new ArrayList<>(options.urlPatterns());
        patterns.addAll(options.extraUrlPatterns());
        try {
            CDPSession client = page.context().newCDPSession(page);
            client.send("Network.enable");
            JsonArray urls = new JsonArray();
            for (String pattern : patterns) {
                // Crawlee passes substrings; CDP matches whole URLs with `*` wildcards.
                urls.add(pattern.contains("*") ? pattern : "*" + pattern + "*");
            }
            JsonObject params = new JsonObject();
            params.add("urls", urls);
            client.send("Network.setBlockedURLs", params);
        } catch (RuntimeException e) {
            Log.warnOnce(LOG, "blockRequests() helper is incompatible with non-Chromium browsers.");
        }
    }

    /** Snapshots the DOM (expanding shadow roots and inlining iframes unless disabled) and parses it with jsoup. */
    public static Document parseWithJsoup(Page page, boolean ignoreShadowRoots, boolean ignoreIframes) {
        String serialize = ignoreShadowRoots ? "null" : "(" + PageSnapshotScripts.expandShadowRoots() + ")";
        JSHandle snapshot = page.evaluateHandle("(" + PageSnapshotScripts.snapshotPageWithIframes() + ")(document, " + serialize + ")");
        try {
            String html = String.valueOf(snapshot.getProperty("html").jsonValue());
            Document document = Jsoup.parse(html, page.url());
            if (page.frames().size() > 1 && !ignoreIframes) {
                Map<String, JSHandle> iframes = snapshot.getProperty("iframes").getProperties();
                for (Map.Entry<String, JSHandle> entry : iframes.entrySet()) {
                    try {
                        ElementHandle element = entry.getValue().asElement();
                        Frame iframe = element == null ? null : element.contentFrame();
                        if (iframe != null) {
                            String contents;
                            try {
                                contents = iframe.locator("body").first().innerHTML();
                            } catch (RuntimeException e) {
                                contents = iframe.content();
                            }
                            for (Element placeholder : document.select("iframe[data-crawlee-iframe-id=" + entry.getKey() + "]")) {
                                Element replacement = new Element("div").addClass("crawlee-iframe-replacement");
                                replacement.append(contents);
                                placeholder.replaceWith(replacement);
                            }
                        }
                    } catch (RuntimeException e) {
                        LOG.warn("Failed to extract iframe content: {}", e.toString());
                    }
                }
            }
            document.select("[data-crawlee-iframe-id]").removeAttr("data-crawlee-iframe-id");
            return document;
        } finally {
            snapshot.dispose();
        }
    }

    public static void infiniteScroll(Page page, InfiniteScrollOptions options) {
        long startNanos = System.nanoTime();
        final long checkIntervalMillis = 1000;
        final int scrollHeightIfZero = 10_000;
        AtomicInteger newRequested = new AtomicInteger();
        int[] oldRequested = {0};
        int[] matchNumber = {0};
        long[] scrolledDistance = {0};
        List<String> maybeInfiniteScrollTypes = List.of("xhr", "fetch", "websocket", "other");
        Consumer<com.microsoft.playwright.Request> onRequest = request -> {
            if (maybeInfiniteScrollTypes.contains(request.resourceType())) {
                newRequested.incrementAndGet();
            }
        };
        page.onRequest(onRequest);
        try {
            long waitForSecs = Math.max(0, options.waitFor().toSeconds());
            long lastCheck = System.nanoTime();
            boolean finished = false;
            while (!finished) {
                Object height = page.evaluate("() => document.body.scrollHeight");
                long bodyScrollHeight = height instanceof Number n ? n.longValue() : 0;
                long delta = bodyScrollHeight == 0 ? scrollHeightIfZero : bodyScrollHeight;
                page.mouse().wheel(0, delta);
                scrolledDistance[0] += delta;
                page.waitForTimeout(250);
                if (options.scrollDownAndUp()) {
                    page.mouse().wheel(0, -100);
                }
                if (options.buttonSelector().isPresent()) {
                    ElementHandle button = page.querySelector(options.buttonSelector().get());
                    if (button != null && button.boundingBox() != null) {
                        button.click(new ElementHandle.ClickOptions().setDelay(10));
                    }
                }
                if (options.stopScrollCallback().isPresent() && options.stopScrollCallback().get().getAsBoolean()) {
                    break;
                }
                // Crawlee runs this check on a 1 s interval; here it runs once per second from the loop.
                if (System.nanoTime() - lastCheck >= checkIntervalMillis * 1_000_000L) {
                    lastCheck = System.nanoTime();
                    if (oldRequested[0] == newRequested.get()) {
                        matchNumber[0]++;
                        if (matchNumber[0] >= waitForSecs) {
                            finished = true;
                        }
                    } else {
                        matchNumber[0] = 0;
                        oldRequested[0] = newRequested.get();
                    }
                    long elapsedSecs = (System.nanoTime() - startNanos) / 1_000_000_000L;
                    if (!options.timeout().isZero() && elapsedSecs > options.timeout().toSeconds()) {
                        finished = true;
                    }
                    if (options.maxScrollHeight() > 0 && scrolledDistance[0] >= options.maxScrollHeight()) {
                        finished = true;
                    }
                }
            }
        } finally {
            page.offRequest(onRequest);
        }
    }

    /** Saves a JPEG screenshot and/or the HTML to the key-value store. */
    public static SaveSnapshotResult saveSnapshot(Page page, SaveSnapshotOptions options, CrawlerScope scope) {
        try {
            KeyValueStore store = options.keyValueStoreName().isPresent()
                    ? KeyValueStore.open(scope, options.keyValueStoreName().get())
                    : KeyValueStore.open(scope, StorageIdentifier.defaultStorage());
            Optional<String> screenshotKey = Optional.empty();
            Optional<String> htmlKey = Optional.empty();
            if (options.saveScreenshot()) {
                String key = options.key() + ".jpg";
                byte[] screenshot = page.screenshot(new Page.ScreenshotOptions()
                        .setFullPage(true)
                        .setQuality(options.screenshotQuality())
                        .setType(com.microsoft.playwright.options.ScreenshotType.JPEG)
                        .setAnimations(com.microsoft.playwright.options.ScreenshotAnimations.DISABLED));
                store.setValue(key, screenshot, new RecordOptions(Optional.of("image/jpeg")));
                screenshotKey = Optional.of(key);
            }
            if (options.saveHtml()) {
                String key = options.key() + ".html";
                store.setValue(key, page.content(), new RecordOptions(Optional.of("text/html")));
                htmlKey = Optional.of(key);
            }
            return new SaveSnapshotResult(screenshotKey, htmlKey);
        } catch (RuntimeException e) {
            throw new IllegalStateException("saveSnapshot with key " + options.key() + " failed.\nCause:" + e.getMessage(), e);
        }
    }

    /**
     * Navigates honouring the request's method, headers and payload: GET with headers uses extra HTTP headers, other
     * methods intercept the first request with a one-shot route. The response may be absent (e.g. about: URLs).
     */
    public static Optional<Response> gotoExtended(Page page, Request request, Page.NavigateOptions options) {
        Map<String, String> headers = request.headers();
        boolean isGet = request.method() == HttpMethod.GET;
        Optional<byte[]> payload = request.payload();
        if (!isGet || payload.isPresent()) {
            LOG.debug("Using other request methods than GET, rewriting headers and adding payloads has a high impact on performance "
                    + "in recent versions of Playwright. Use only when necessary.");
            AtomicBoolean wasCalled = new AtomicBoolean();
            Consumer<Route> interceptor = route -> {
                try {
                    if (!wasCalled.compareAndSet(false, true)) {
                        route.resume();
                        return;
                    }
                    Route.ResumeOptions overrides = new Route.ResumeOptions();
                    if (!isGet) {
                        overrides.setMethod(request.method().name());
                    }
                    payload.ifPresent(overrides::setPostData);
                    if (!headers.isEmpty()) {
                        overrides.setHeaders(headers);
                    }
                    route.resume(overrides);
                } catch (RuntimeException e) {
                    LOG.debug("Error inside request interceptor", e);
                }
            };
            page.route("**/*", interceptor);
            try {
                return Optional.ofNullable(page.navigate(request.url(), options));
            } finally {
                try {
                    page.unroute("**/*", interceptor);
                } catch (RuntimeException ignored) {
                    // page may be gone
                }
            }
        }
        if (!headers.isEmpty()) {
            page.setExtraHTTPHeaders(headers);
        }
        return Optional.ofNullable(page.navigate(request.url(), options));
    }

    /** Clicks every element matching the selector, intercepts the navigations/popups they trigger and enqueues the URLs. */
    public static AddRequestsBatchedResult enqueueLinksByClickingElements(Page page, RequestManager requestManager, ClickElementsOptions options) {
        return ClickElements.enqueueLinksByClickingElements(page, requestManager, options);
    }

    /**
     * Waits for a Cloudflare challenge to resolve; returns the post-challenge response when one was observed.
     *
     * <p>{@code options.sleep()} is the pause between challenge checks and clicks (Crawlee's
     * {@code preChallengeSleepSecs}); the final wait for the challenge to clear is 10 seconds, capped by
     * {@code options.timeout()} measured from the start.
     */
    public static Optional<Response> handleCloudflareChallenge(Page page, String url, CloudflareChallengeOptions options, Optional<Response> response) {
        long startNanos = System.nanoTime();
        Map<String, String> headers = response.map(Response::headers).orElse(Map.of());
        boolean likelyChallenge = "challenge".equals(headers.get("cf-mitigated"))
                || (response.map(Response::status).orElse(0) == 403 && headers.containsKey("cf-ray"));
        boolean detected = isCloudflareChallenge(page);
        for (int i = 0; !detected && likelyChallenge && i < 10; i++) {
            throwIfBlockedByCloudflare(page, url);
            page.waitForTimeout(500);
            detected = isCloudflareChallenge(page);
        }
        if (!detected) {
            throwIfBlockedByCloudflare(page, url);
            return Optional.empty();
        }
        LOG.debug("Detected Cloudflare challenge at {}, trying to solve it. This can take up to {} seconds.", url, options.timeout().toSeconds());
        Object rect = evaluateQuietly(page, "() => { const div = document.querySelector('.main-content div:has(input[id^=\"cf-chl-widget-\"])') "
                + "?? document.querySelector('.main-content div'); const r = div?.getBoundingClientRect(); return r ? { x: r.x, y: r.y } : null; }");
        if (!(rect instanceof Map<?, ?> box) || !(box.get("x") instanceof Number bx) || !(box.get("y") instanceof Number by)) {
            return Optional.empty();
        }
        double x = bx.doubleValue() + 30;
        double y = by.doubleValue() + 25;
        for (int i = 0; i < 10; i++) {
            page.waitForTimeout(options.sleep().toMillis());
            if (!isCloudflareChallenge(page)) {
                break;
            }
            double xRandomized = x + Math.round(100 * 10 * Math.random()) / 100.0;
            double yRandomized = y + Math.round(100 * 10 * Math.random()) / 100.0;
            LOG.debug("Trying to click on the Cloudflare checkbox at {} ({}, {})", url, xRandomized, yRandomized);
            page.mouse().click(xRandomized, yRandomized);
            page.mouse().click(xRandomized, yRandomized + 35);
        }
        long elapsedMillis = (System.nanoTime() - startNanos) / 1_000_000L;
        long finalWait = Math.max(0, Math.min(10_000, options.timeout().toMillis() - elapsedMillis));
        page.waitForTimeout(finalWait);
        if (isCloudflareChallenge(page)) {
            throw new SessionException("Blocked by Cloudflare when processing " + url);
        }
        throwIfBlockedByCloudflare(page, url);
        return Optional.ofNullable(page.reload());
    }

    private static boolean isCloudflareChallenge(Page page) {
        Object first = evaluateQuietly(page, "() => !!document.querySelector('.footer .footer-inner .ray-id')");
        if (first instanceof Boolean b) {
            return b;
        }
        try {
            page.waitForLoadState(com.microsoft.playwright.options.LoadState.DOMCONTENTLOADED);
        } catch (RuntimeException ignored) {
            // best effort
        }
        Object second = evaluateQuietly(page, "() => !!document.querySelector('.footer .footer-inner .ray-id')");
        return second instanceof Boolean b && b;
    }

    private static void throwIfBlockedByCloudflare(Page page, String url) {
        Object blocked = evaluateQuietly(page, "() => !!document.querySelector('h1')?.textContent?.trim().includes('Sorry, you have been blocked')");
        if (blocked instanceof Boolean b && b) {
            throw new SessionException("Blocked by Cloudflare when processing " + url);
        }
    }

    private static Object evaluateQuietly(Page page, String expression) {
        try {
            return page.evaluate(expression);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
