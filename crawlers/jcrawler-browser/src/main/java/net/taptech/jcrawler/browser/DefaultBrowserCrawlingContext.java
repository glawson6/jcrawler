package net.taptech.jcrawler.browser;

import net.taptech.jcrawler.basic.crawler.CrawlingContext;
import net.taptech.jcrawler.basic.crawler.DelegatingCrawlingContext;
import net.taptech.jcrawler.basic.errors.NavigationSkippedException;
import net.taptech.jcrawler.basic.links.BaseUrlResolver;
import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions;
import net.taptech.jcrawler.basic.links.ExtractLinksOptions;
import net.taptech.jcrawler.browser.pool.PageLease;
import net.taptech.jcrawler.browser.pool.PageOps;
import net.taptech.jcrawler.request.AddRequestsBatchedResult;
import net.taptech.jcrawler.request.RequestSource;
import net.taptech.jcrawler.utils.url.EnqueueStrategy;

import java.util.List;
import java.util.Optional;

/** The browser context built by {@link BrowserCrawler}. */
public class DefaultBrowserCrawlingContext<P, R> extends DelegatingCrawlingContext implements BrowserCrawlingContext<P, R> {

    private final PageLease<P> lease;
    private final PageOps<P, R> pageOps;
    private volatile R response;
    private volatile NavigationOptions gotoOptions;
    private final boolean navigationSkipped;

    public DefaultBrowserCrawlingContext(CrawlingContext base, PageLease<P> lease, PageOps<P, R> pageOps) {
        super(base);
        this.lease = lease;
        this.pageOps = pageOps;
        this.navigationSkipped = base.request().skipNavigation();
    }

    public PageOps<P, R> pageOps() {
        return pageOps;
    }

    public boolean navigationSkipped() {
        return navigationSkipped;
    }

    @Override
    public P page() {
        return lease.page();
    }

    @Override
    public PageLease<P> lease() {
        return lease;
    }

    @Override
    public R response() {
        if (navigationSkipped) {
            throw new NavigationSkippedException("The `response` property is not available - `skipNavigation` was used");
        }
        R r = response;
        if (r == null) {
            throw new IllegalStateException("The `response` property is not available. This might mean that you're trying to access it before "
                    + "navigation or that navigation resulted in `null` (e.g. `about:` URLs, or in Firefox a page that runs `location.replace()` while loading)");
        }
        return r;
    }

    @Override
    public boolean hasResponse() {
        return response != null;
    }

    @Override
    public void setResponse(R response) {
        this.response = response;
    }

    @Override
    public NavigationOptions gotoOptions() {
        NavigationOptions o = gotoOptions;
        if (o == null) {
            throw new IllegalStateException("The `gotoOptions` property is not available until `prepareNavigation` runs.");
        }
        return o;
    }

    void setGotoOptions(NavigationOptions options) {
        this.gotoOptions = options;
    }

    @Override
    public List<String> extractLinks(ExtractLinksOptions options) {
        String base = options.baseUrl().orElseGet(() -> request().loadedUrl().orElse(request().url()));
        try {
            return lease.run(() -> pageOps.extractLinks(page(), options.selector().orElse("a"), base));
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("extractLinks failed", e);
        }
    }

    @Override
    public AddRequestsBatchedResult enqueueLinks(EnqueueUrlsOptions options) {
        Optional<EnqueueStrategy> strategy = Optional.of(options.strategy().orElse(EnqueueStrategy.SAME_HOSTNAME));
        String baseUrl = BaseUrlResolver.resolve(options.strategy(), options.baseUrl(), request().url(), request().loadedUrl());
        List<String> urls = extractLinks(new ExtractLinksOptions(options.selector(), options.baseUrl()));
        EnqueueUrlsOptions effective = options.toBuilder().baseUrl(baseUrl).strategy(strategy.get()).build();
        return addRequests(urls.stream().map(RequestSource::of).toList(), effective);
    }
}
