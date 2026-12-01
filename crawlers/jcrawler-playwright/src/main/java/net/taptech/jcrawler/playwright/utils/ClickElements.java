package net.taptech.jcrawler.playwright.utils;

import com.microsoft.playwright.ElementHandle;
import com.microsoft.playwright.Frame;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Route;
import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions;
import net.taptech.jcrawler.basic.links.LinkFilterPipeline;
import net.taptech.jcrawler.request.AddRequestsBatchedOptions;
import net.taptech.jcrawler.request.AddRequestsBatchedResult;
import net.taptech.jcrawler.request.RequestManager;
import net.taptech.jcrawler.request.RequestOptions;
import net.taptech.jcrawler.request.RequestSource;
import net.taptech.jcrawler.utils.url.EnqueueStrategy;
import net.taptech.jcrawler.utils.url.Urls;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Click-to-enqueue: clicks elements, captures the navigations, popups and history changes they trigger without
 * leaving the page, and enqueues the captured URLs.
 *
 * <p>Ported from packages/playwright-crawler/src/internals/enqueue-links/click-elements.ts.
 */
final class ClickElements {

    private static final Logger LOG = LoggerFactory.getLogger(ClickElements.class);
    private static final int STARTING_Z_INDEX = 2_147_400_000;

    /** One captured navigation; popups and history changes carry only a URL. */
    record Intercepted(String url, Map<String, String> headers, Optional<String> method, Optional<byte[]> payload) {
        static Intercepted ofUrl(String url) {
            return new Intercepted(url, Map.of(), Optional.empty(), Optional.empty());
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Intercepted other && url.equals(other.url) && headers.equals(other.headers) && method.equals(other.method)
                    && payload.map(p -> other.payload.map(q -> java.util.Arrays.equals(p, q)).orElse(false)).orElse(other.payload.isEmpty());
        }

        @Override
        public int hashCode() {
            return url.hashCode() * 31 + method.hashCode();
        }
    }

    private ClickElements() {
    }

    static AddRequestsBatchedResult enqueueLinksByClickingElements(Page page, RequestManager requestManager, ClickElementsOptions options) {
        List<Intercepted> intercepted = clickElementsAndInterceptNavigationRequests(page, options);
        String baseUrl = options.baseUrl().orElseGet(page::url);
        EnqueueUrlsOptions.Builder enqueue = EnqueueUrlsOptions.builder().baseUrl(baseUrl).userData(options.userData()).forefront(options.forefront());
        options.label().ifPresent(enqueue::label);
        EnqueueUrlsOptions enqueueOptions = enqueue.build();
        EnqueueStrategy strategy = options.strategy().orElse(EnqueueStrategy.ALL);
        List<RequestSource> sources = new ArrayList<>();
        int skippedByFilters = 0;
        int skippedByTransform = 0;
        for (Intercepted request : intercepted) {
            RequestOptions.Builder b = RequestOptions.builder(request.url()).headers(request.headers());
            request.method().ifPresent(b::method);
            request.payload().ifPresent(b::payload);
            Optional<RequestOptions> created = LinkFilterPipeline.createRequestOptions(RequestSource.of(b.build()), enqueueOptions, strategy);
            if (created.isEmpty()) {
                continue;
            }
            RequestOptions candidate = created.get();
            if (!LinkFilterPipeline.matchesPatterns(candidate.url(), options.include(), options.exclude())) {
                skippedByFilters++;
                continue;
            }
            if (options.strategy().isPresent() && !Urls.filterUrl(candidate.url(), baseUrl, strategy).allowed()) {
                skippedByFilters++;
                continue;
            }
            if (options.transformRequestFunction().isPresent()) {
                Optional<RequestOptions> transformed = LinkFilterPipeline.applyTransform(candidate, options.transformRequestFunction().get());
                if (transformed.isEmpty()) {
                    skippedByTransform++;
                    continue;
                }
                candidate = transformed.get();
            }
            sources.add(RequestSource.of(candidate));
        }
        if (skippedByFilters > 0 || skippedByTransform > 0) {
            LOG.debug("enqueueLinksByClickingElements: skipped {} URL(s) by filters and {} by the transform function.", skippedByFilters, skippedByTransform);
        }
        return requestManager.addRequestsBatched(sources, AddRequestsBatchedOptions.builder().forefront(options.forefront()).build());
    }

    static List<Intercepted> clickElementsAndInterceptNavigationRequests(Page page, ClickElementsOptions options) {
        Set<Intercepted> unique = new LinkedHashSet<>();
        Consumer<Route> onInterceptedRequest = route -> {
            com.microsoft.playwright.Request request = route.request();
            if (!isTopFrameNavigationRequest(page, request)) {
                route.resume();
                return;
            }
            unique.add(new Intercepted(request.url(), request.headers(), Optional.ofNullable(request.method()),
                    Optional.ofNullable(request.postDataBuffer())));
            if (request.redirectedFrom() != null) {
                route.fulfill(new Route.FulfillOptions().setBody("")); // prevents 301/302 redirects
                return;
            }
            route.abort("aborted"); // prevents the navigation
        };
        Consumer<Page> onPopup = popup -> {
            unique.add(Intercepted.ofUrl(popup.url()));
            try {
                popup.close();
            } catch (RuntimeException e) {
                LOG.debug("enqueueLinksByClickingElements: Could not close spawned page.", e);
            }
        };
        Consumer<Frame> onFrameNavigated = frame -> {
            if (frame.equals(page.mainFrame())) {
                unique.add(Intercepted.ofUrl(frame.url()));
            }
        };
        page.context().route("**", onInterceptedRequest);
        page.onFrameNavigated(onFrameNavigated);
        page.onPopup(onPopup);
        try {
            preventHistoryNavigation(page);
            clickElements(page, options.selector(), options.clickTimeout());
            waitForPageIdle(page, options.waitForPageIdle().toMillis(), options.maxWaitForPageIdle().toMillis());
            restoreHistoryNavigationAndSaveCapturedUrls(page, unique);
        } finally {
            page.offFrameNavigated(onFrameNavigated);
            page.offPopup(onPopup);
            try {
                page.context().unroute("**", onInterceptedRequest);
            } catch (RuntimeException e) {
                LOG.debug("enqueueLinksByClickingElements: unroute failed", e);
            }
        }
        return new ArrayList<>(unique);
    }

    private static boolean isTopFrameNavigationRequest(Page page, com.microsoft.playwright.Request request) {
        try {
            return request.isNavigationRequest() && request.frame().equals(page.mainFrame());
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static void preventHistoryNavigation(Page page) {
        page.evaluate("() => {"
                + "window.__originalHistory__ = window.history;"
                + "delete window.history;"
                + "window.history = { stateHistory: [], length: 0, state: {}, go() {}, back() {}, forward() {},"
                + "  pushState(...args) { this.stateHistory.push(args); }, replaceState(...args) { this.stateHistory.push(args); } };"
                + "}");
    }

    private static final String UPDATE_ELEMENT_CSS = "(el, zIndex) => {"
            + "el.style.visibility = 'visible'; el.style.display = 'block'; el.style.position = 'fixed';"
            + "el.style.zIndex = String(zIndex); el.style.left = '0'; el.style.top = '0';"
            + "const boundingRect = el.getBoundingClientRect();"
            + "if (!boundingRect.height) el.style.height = '10px';"
            + "if (!boundingRect.width) el.style.width = '10px';"
            + "}";

    static void clickElements(Page page, String selector, Optional<java.time.Duration> clickTimeout) {
        List<ElementHandle> handles = page.querySelectorAll(selector);
        LOG.debug("enqueueLinksByClickingElements: There are {} elements to click.", handles.size());
        int clicked = 0;
        int zIndex = STARTING_Z_INDEX;
        boolean shouldLogWarning = true;
        for (ElementHandle handle : handles) {
            try {
                handle.evaluate(UPDATE_ELEMENT_CSS, zIndex++);
                ElementHandle.ClickOptions clickOptions = new ElementHandle.ClickOptions();
                clickTimeout.ifPresent(t -> clickOptions.setTimeout(t.toMillis()));
                handle.click(clickOptions);
                clicked++;
            } catch (RuntimeException e) {
                String message = String.valueOf(e.getMessage());
                if (shouldLogWarning && (message.contains("detached") || message.contains("not attached"))) {
                    LOG.warn("An element with selector {} that you're trying to click has been removed from the page. "
                            + "This was probably caused by an earlier click which triggered some JavaScript on the page that caused it to change. "
                            + "If you're trying to enqueue pagination links, we suggest using the \"next\" button, if available and going one by one.", selector);
                    shouldLogWarning = false;
                }
                LOG.debug("enqueueLinksByClickingElements: Click failed.", e);
            }
        }
        LOG.debug("enqueueLinksByClickingElements: Successfully clicked {} elements out of {}", clicked, handles.size());
    }

    /** Waits until the page shows no activity for {@code waitForPageIdleMillis}, at most {@code maxWaitForPageIdleMillis}. */
    static void waitForPageIdle(Page page, long waitForPageIdleMillis, long maxWaitForPageIdleMillis) {
        AtomicLong lastActivity = new AtomicLong(System.nanoTime());
        Consumer<com.microsoft.playwright.Request> onRequest = r -> lastActivity.set(System.nanoTime());
        Consumer<Frame> onFrame = f -> lastActivity.set(System.nanoTime());
        Consumer<Page> onPopup = p -> lastActivity.set(System.nanoTime());
        page.onRequest(onRequest);
        page.onFrameNavigated(onFrame);
        page.onPopup(onPopup);
        long start = System.nanoTime();
        try {
            while (true) {
                long now = System.nanoTime();
                if ((now - lastActivity.get()) / 1_000_000L >= waitForPageIdleMillis) {
                    return;
                }
                if ((now - start) / 1_000_000L >= maxWaitForPageIdleMillis) {
                    LOG.debug("enqueueLinksByClickingElements: Page still showed activity after {}ms. "
                            + "This is probably due to the website itself dispatching requests, but some links may also have been missed.", maxWaitForPageIdleMillis);
                    return;
                }
                page.waitForTimeout(50); // lets Playwright dispatch the events that update lastActivity
            }
        } finally {
            page.offRequest(onRequest);
            page.offFrameNavigated(onFrame);
            page.offPopup(onPopup);
        }
    }

    @SuppressWarnings("unchecked")
    private static void restoreHistoryNavigationAndSaveCapturedUrls(Page page, Set<Intercepted> requests) {
        Object state = page.evaluate("() => { const { stateHistory } = window.history; window.history = window.__originalHistory__; return stateHistory; }");
        if (!(state instanceof List<?> entries)) {
            return;
        }
        for (Object entry : entries) {
            try {
                List<Object> args = (List<Object>) entry;
                String stateUrl = String.valueOf(args.get(args.size() - 1));
                Urls.tryAbsoluteUrl(stateUrl, page.url()).ifPresent(url -> requests.add(Intercepted.ofUrl(url)));
            } catch (RuntimeException e) {
                LOG.debug("enqueueLinksByClickingElements: Failed to resolve a history state URL", e);
            }
        }
    }
}
