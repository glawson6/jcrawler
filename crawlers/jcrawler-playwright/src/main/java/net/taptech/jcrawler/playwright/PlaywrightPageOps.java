package net.taptech.jcrawler.playwright;

import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.Response;
import com.microsoft.playwright.TimeoutError;
import net.taptech.jcrawler.browser.pool.PageOps;
import net.taptech.jcrawler.utils.url.Urls;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Page and response operations on Playwright objects; called on the worker thread.
 *
 * <p>Ported from the page helpers in packages/browser-crawler/src/internals/browser-crawler.ts.
 */
public final class PlaywrightPageOps implements PageOps<Page, Response> {

    private static final Pattern TIMEOUT_MESSAGE = Pattern.compile("(?i)timeout.*exceeded");

    @Override
    public String url(Page page) {
        return page.url();
    }

    @Override
    public void stopLoading(Page page) {
        try {
            page.evaluate("() => window.stop()");
        } catch (RuntimeException ignored) {
            // best effort
        }
    }

    @Override
    public void close(Page page) {
        if (!page.isClosed()) {
            page.close();
        }
    }

    @Override
    public void setDefaultTimeout(Page page, Duration timeout) {
        double millis = Math.max(1, timeout.toMillis());
        page.setDefaultTimeout(millis);
        page.setDefaultNavigationTimeout(millis);
    }

    @Override
    public List<String> foundSelectors(Page page, List<String> selectors) {
        List<String> found = new ArrayList<>();
        for (String selector : selectors) {
            if (page.querySelector(selector) != null) {
                found.add(selector);
            }
        }
        return found;
    }

    /** Ported from {@code extractUrlsFromPage} in browser-crawler.ts. */
    @Override
    @SuppressWarnings("unchecked")
    public List<String> extractLinks(Page page, String selector, String baseUrl) {
        String effectiveSelector = selector == null || selector.isBlank() ? "a" : selector;
        String base = baseUrl == null ? "" : baseUrl;
        Object hrefs = page.evalOnSelectorAll(effectiveSelector, "els => els.map(e => e.getAttribute('href')).filter(Boolean)");
        Object bases = page.evalOnSelectorAll("base", "els => els.map(e => e.getAttribute('href')).filter(Boolean)");
        if (bases instanceof List<?> baseList && !baseList.isEmpty() && baseList.get(0) != null) {
            Optional<String> absoluteBase = Urls.tryAbsoluteUrl(String.valueOf(baseList.get(0)), base);
            if (absoluteBase.isPresent()) {
                base = absoluteBase.get();
            }
        }
        Set<String> urls = new LinkedHashSet<>();
        for (Object o : hrefs instanceof List<?> l ? (List<Object>) l : List.<Object>of()) {
            String href = String.valueOf(o);
            if (href.isEmpty()) {
                continue;
            }
            if (!Urls.isAbsolute(href) && base.isEmpty()) {
                throw new IllegalArgumentException("An extracted URL: " + href + " is relative and options.baseUrl is not set. "
                        + "Use options.baseUrl in enqueueLinks() to automatically resolve relative URLs.");
            }
            Optional<String> resolved = base.isEmpty() ? Optional.of(href) : Urls.tryAbsoluteUrl(href, base);
            resolved.ifPresent(urls::add);
        }
        return new ArrayList<>(urls);
    }

    @Override
    public int status(Response response) {
        return response.status();
    }

    @Override
    public Optional<String> header(Response response, String name) {
        Map<String, String> headers = response.headers();
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey().equalsIgnoreCase(name)) {
                return Optional.ofNullable(e.getValue());
            }
        }
        return Optional.empty();
    }

    @Override
    public boolean isNavigationTimeout(Throwable error) {
        Throwable t = error;
        while (t != null) {
            if (t instanceof TimeoutError) {
                return true;
            }
            if (t instanceof PlaywrightException && t.getMessage() != null && TIMEOUT_MESSAGE.matcher(t.getMessage()).find()) {
                return true;
            }
            t = t.getCause();
        }
        return error != null && error.getMessage() != null && TIMEOUT_MESSAGE.matcher(error.getMessage()).find();
    }
}
