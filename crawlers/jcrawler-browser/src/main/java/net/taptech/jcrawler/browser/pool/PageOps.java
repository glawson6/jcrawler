package net.taptech.jcrawler.browser.pool;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * The page and response operations the generic browser crawler needs, implemented per automation library.
 * All methods are invoked on the browser's worker thread.
 */
public interface PageOps<P, R> {

    String url(P page);

    /** Best-effort {@code window.stop()}. */
    void stopLoading(P page);

    void close(P page) throws Exception;

    /** Applies a default timeout to every page operation (navigation included). */
    void setDefaultTimeout(P page, Duration timeout);

    /** The subset of {@code selectors} that match at least one element. */
    List<String> foundSelectors(P page, List<String> selectors);

    /** Hrefs of {@code selector} resolved against {@code baseUrl} (honouring a {@code <base>} element). */
    List<String> extractLinks(P page, String selector, String baseUrl);

    int status(R response);

    Optional<String> header(R response, String name);

    /** True when {@code error} is the library's navigation timeout. */
    boolean isNavigationTimeout(Throwable error);
}
