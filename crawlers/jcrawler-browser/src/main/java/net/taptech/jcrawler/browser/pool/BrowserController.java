package net.taptech.jcrawler.browser.pool;

import net.taptech.jcrawler.http.cookies.BrowserCookie;
import net.taptech.jcrawler.utils.Hashing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Owns one launched browser and its {@link BrowserWorker}. Subclasses implement the library-specific operations,
 * which the controller always runs on the worker.
 *
 * <p>Ported from packages/browser-pool/src/abstract-classes/browser-controller.ts.
 */
public abstract class BrowserController<B, P, L, O> {

    protected static final Duration PROCESS_KILL_TIMEOUT = Duration.ofSeconds(5);

    protected final Logger log = LoggerFactory.getLogger(getClass());
    private final String id = Hashing.randomObjectId(17);
    private final BrowserPlugin<B, P, L, O> plugin;
    private final BrowserWorker worker;
    private volatile B browser;
    private volatile LaunchContext<L> launchContext;
    private volatile String proxyUrl;
    private volatile boolean active;
    private final CountDownLatch activated = new CountDownLatch(1);
    private final CountDownLatch hasBrowser = new CountDownLatch(1);
    private final AtomicInteger activePages = new AtomicInteger();
    private final AtomicInteger totalPages = new AtomicInteger();
    private volatile Instant lastPageOpenedAt = Instant.now();
    private final Set<P> closedPages = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));

    protected BrowserController(BrowserPlugin<B, P, L, O> plugin) {
        this.plugin = plugin;
        this.worker = new BrowserWorker(plugin.browserName());
    }

    public String id() { return id; }
    public BrowserPlugin<B, P, L, O> plugin() { return plugin; }
    public BrowserWorker worker() { return worker; }
    public B browser() { return browser; }
    public LaunchContext<L> launchContext() { return launchContext; }
    public Optional<String> proxyUrl() { return Optional.ofNullable(proxyUrl); }
    public void setProxyUrl(String proxyUrl) { this.proxyUrl = proxyUrl; }
    public boolean isActive() { return active; }
    public int activePages() { return activePages.get(); }
    public int totalPages() { return totalPages.get(); }
    public Instant lastPageOpenedAt() { return lastPageOpenedAt; }

    /** True while the worker is executing (a handler, navigation or page creation). */
    public boolean isBusy() {
        return worker.isBusy();
    }

    public void assignBrowser(B browser, LaunchContext<L> context) {
        if (this.browser != null) {
            throw new IllegalStateException("BrowserController already has a browser instance assigned.");
        }
        this.browser = browser;
        this.launchContext = context;
        hasBrowser.countDown();
    }

    public void activate() {
        if (browser == null) {
            throw new IllegalStateException("Cannot activate BrowserController without an assigned browser.");
        }
        active = true;
        activated.countDown();
    }

    public void waitForActive() throws InterruptedException {
        activated.await();
    }

    /** Creates a page on the worker thread. */
    public P newPage(Optional<O> pageOptions) throws Exception {
        activePages.incrementAndGet();
        totalPages.incrementAndGet();
        activated.await();
        P page = worker.run(() -> doNewPage(pageOptions));
        lastPageOpenedAt = Instant.now();
        return page;
    }

    public void registerPageClosed(P page) {
        if (closedPages.add(page)) {
            activePages.decrementAndGet();
        }
    }

    public void close() {
        try {
            hasBrowser.await(PROCESS_KILL_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            try {
                worker.run(() -> {
                    doClose();
                    return null;
                }, PROCESS_KILL_TIMEOUT);
                active = false;
            } catch (Exception e) {
                log.debug("Could not close browser {}: {}", id, e.toString());
                kill();
                return;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            worker.close();
        }
    }

    public void kill() {
        try {
            worker.run(() -> {
                doKill();
                return null;
            }, Duration.ofSeconds(2));
        } catch (Exception e) {
            log.debug("Could not kill browser {}: {}", id, e.toString());
        } finally {
            active = false;
            worker.closeNow();
        }
    }

    public List<BrowserCookie> getCookies(P page) throws Exception {
        return worker.run(() -> doGetCookies(page));
    }

    public void setCookies(P page, List<BrowserCookie> cookies) throws Exception {
        worker.run(() -> {
            doSetCookies(page, cookies);
            return null;
        });
    }

    /** Attaches the fingerprint to a page (init script, headers); on the worker thread. */
    public abstract void injectFingerprint(P page, Fingerprint fingerprint) throws Exception;

    protected abstract P doNewPage(Optional<O> pageOptions) throws Exception;

    protected abstract void doClose() throws Exception;

    protected abstract void doKill() throws Exception;

    protected abstract List<BrowserCookie> doGetCookies(P page) throws Exception;

    protected abstract void doSetCookies(P page, List<BrowserCookie> cookies) throws Exception;
}
