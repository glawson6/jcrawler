package net.taptech.jcrawler.browser.pool;

import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.errors.SessionException;
import net.taptech.jcrawler.session.Session;
import net.taptech.jcrawler.utils.Hashing;
import net.taptech.jcrawler.utils.LruCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The default {@link BrowserPool}: launches browsers through the configured plugins, reuses browsers with spare
 * capacity, retires browsers after a page count or idle period and closes retired browsers once they are empty.
 *
 * <p>Ported from packages/browser-pool/src/browser-pool.ts. Differences: one worker thread per browser (see
 * {@link BrowserWorker}); a busy browser is skipped when picking one for a new page so handlers run in parallel
 * across browsers; fingerprints come from a {@link FingerprintProvider}.
 */
public final class DefaultBrowserPool<B, P, L, O> implements BrowserPool<P> {

    private static final Duration PAGE_CLOSE_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration PAGE_CLOSE_KILL_DELAY = Duration.ofSeconds(1);
    private static final Duration BROWSER_KILLER_INTERVAL = Duration.ofSeconds(10);
    private static final Duration SLOT_POLL_INTERVAL = Duration.ofMillis(500);

    private final Logger log = LoggerFactory.getLogger(DefaultBrowserPool.class);
    private final BrowserPoolOptions<B, P, L, O> options;
    private final CrawlerScope scope;
    private final List<BrowserPoolOptions.PreLaunchHook<L>> preLaunchHooks;
    private final List<BrowserPoolOptions.PrePageCreateHook<B, P, L, O>> prePageCreateHooks;
    private final List<BrowserPoolOptions.PageHook<B, P, L, O>> postPageCreateHooks;
    private final Optional<FingerprintProvider> fingerprintProvider;
    private final Optional<LruCache<String, Fingerprint>> fingerprintCache;
    private final AtomicLong pageCounter = new AtomicLong();
    private final Map<String, PageLease<P>> pages = new ConcurrentHashMap<>();
    private final Set<BrowserController<B, P, L, O>> starting = ConcurrentHashMap.newKeySet();
    private final Set<BrowserController<B, P, L, O>> active = ConcurrentHashMap.newKeySet();
    private final Set<BrowserController<B, P, L, O>> retired = ConcurrentHashMap.newKeySet();
    private final List<BrowserPoolListener<P>> listeners = new CopyOnWriteArrayList<>();
    private final ReentrantLock newPageLock = new ReentrantLock();
    private final ReentrantLock capacityLock = new ReentrantLock();
    private final Condition capacityChanged = capacityLock.newCondition();
    private final ScheduledFuture<?> killer;
    private final ScheduledFuture<?> retirer;
    private volatile boolean destroyed;

    public DefaultBrowserPool(BrowserPoolOptions<B, P, L, O> options, CrawlerScope scope) {
        this.options = options;
        this.scope = scope;
        List<BrowserPoolOptions.PreLaunchHook<L>> pre = new ArrayList<>(options.preLaunchHooks());
        List<BrowserPoolOptions.PrePageCreateHook<B, P, L, O>> prePage = new ArrayList<>();
        List<BrowserPoolOptions.PageHook<B, P, L, O>> postPage = new ArrayList<>();
        if (options.useFingerprints()) {
            this.fingerprintProvider = Optional.of(options.fingerprintProvider().orElseGet(StaticFingerprintProvider::new));
            this.fingerprintCache = options.useFingerprintCache() ? Optional.of(new LruCache<>(options.fingerprintCacheSize())) : Optional.empty();
            pre.add(this::fingerprintPreLaunchHook);
            prePage.add(this::fingerprintPrePageCreateHook);
            postPage.add(this::fingerprintPostPageCreateHook);
        } else {
            this.fingerprintProvider = Optional.empty();
            this.fingerprintCache = Optional.empty();
        }
        prePage.addAll(options.prePageCreateHooks());
        postPage.addAll(options.postPageCreateHooks());
        this.preLaunchHooks = List.copyOf(pre);
        this.prePageCreateHooks = List.copyOf(prePage);
        this.postPageCreateHooks = List.copyOf(postPage);
        long killerMillis = Math.min(BROWSER_KILLER_INTERVAL.toMillis(), options.closeInactiveBrowserAfter().toMillis());
        this.killer = scope.scheduler().scheduleAtFixedRate(this::closeInactiveRetiredBrowsers, killerMillis, killerMillis, TimeUnit.MILLISECONDS);
        long retireMillis = options.retireInactiveBrowserAfter().toMillis();
        this.retirer = scope.scheduler().scheduleAtFixedRate(this::retireInactiveBrowsers, retireMillis, retireMillis, TimeUnit.MILLISECONDS);
    }

    public BrowserPoolOptions<B, P, L, O> options() {
        return options;
    }

    public List<BrowserPlugin<B, P, L, O>> plugins() {
        return options.plugins();
    }

    public Set<BrowserController<B, P, L, O>> activeBrowserControllers() {
        return Set.copyOf(active);
    }

    public Set<BrowserController<B, P, L, O>> retiredBrowserControllers() {
        return Set.copyOf(retired);
    }

    public int openBrowserCount() {
        return starting.size() + active.size() + retired.size();
    }

    @Override
    public PageOps<P, ?> pageOps() {
        return options.plugins().get(0).pageOps();
    }

    // --- pages ---

    @Override
    @SuppressWarnings("unchecked")
    public PageLease<P> newPage(NewPageOptions newPageOptions) throws Exception {
        if (destroyed) {
            throw new IllegalStateException("The browser pool has been destroyed.");
        }
        String id = newPageOptions.id().orElseGet(() -> Hashing.randomObjectId(21));
        if (pages.containsKey(id)) {
            throw new IllegalStateException("Page with ID: " + id + " already exists.");
        }
        BrowserPlugin<B, P, L, O> plugin = newPageOptions.plugin().map(p -> (BrowserPlugin<B, P, L, O>) p).orElseGet(this::pickBrowserPlugin);
        if (!options.plugins().contains(plugin)) {
            throw new IllegalArgumentException("Provided browserPlugin is not one of the plugins used by BrowserPool.");
        }
        Optional<String> proxyUrl = newPageOptions.effectiveProxyUrl();
        boolean ignoreTls = newPageOptions.effectiveIgnoreTlsErrors();
        Optional<O> userPageOptions = newPageOptions.pageOptions().map(o -> (O) o);
        BrowserController<B, P, L, O> controller;
        newPageLock.lockInterruptibly();
        try {
            controller = pickBrowserWithFreeCapacity(plugin, proxyUrl).orElse(null);
            while (controller == null && !hasFreeBrowserSlot()) {
                awaitCapacityChange();
                controller = pickBrowserWithFreeCapacity(plugin, proxyUrl).orElse(null);
            }
            if (controller == null) {
                controller = launchBrowser(id, plugin, Optional.empty(), proxyUrl, ignoreTls, newPageOptions.session());
            }
        } finally {
            newPageLock.unlock();
        }
        return createPageForBrowser(id, controller, userPageOptions, proxyUrl, ignoreTls);
    }

    /** Launches a dedicated browser for one page, bypassing the capacity rules. */
    public PageLease<P> newPageInNewBrowser(String id, Optional<L> launchOptions, Optional<O> pageOptions) throws Exception {
        if (pages.containsKey(id)) {
            throw new IllegalStateException("Page with ID: " + id + " already exists.");
        }
        BrowserController<B, P, L, O> controller = launchBrowser(id, pickBrowserPlugin(), launchOptions, Optional.empty(), false, Optional.empty());
        return createPageForBrowser(id, controller, pageOptions, Optional.empty(), false);
    }

    private PageLease<P> createPageForBrowser(String pageId, BrowserController<B, P, L, O> controller, Optional<O> userPageOptions,
                                              Optional<String> proxyUrl, boolean ignoreTls) throws Exception {
        controller.waitForActive();
        Optional<O> pageOptions = Optional.empty();
        if (controller.launchContext().useIncognitoPages()) {
            pageOptions = Optional.ofNullable(controller.plugin().newPageOptions(proxyUrl, ignoreTls, userPageOptions));
        }
        for (BrowserPoolOptions.PrePageCreateHook<B, P, L, O> hook : prePageCreateHooks) {
            pageOptions = hook.run(pageId, controller, pageOptions);
        }
        P page;
        try {
            Optional<O> finalPageOptions = pageOptions;
            page = controller.worker().run(() -> controller.newPage(finalPageOptions), options.operationTimeout());
        } catch (Exception err) {
            retireBrowserController(controller);
            throw new IllegalStateException("browserController.newPage() failed: " + controller.id() + "\nCause:" + err.getMessage(), err);
        }
        PageLease<P> lease = new PageLease<>(pageId, page, controller, this);
        pages.put(pageId, lease);
        if (controller.totalPages() >= options.retireBrowserAfterPageCount()) {
            retireBrowserController(controller);
        }
        for (BrowserPoolOptions.PageHook<B, P, L, O> hook : postPageCreateHooks) {
            controller.worker().runVoid(() -> hook.run(page, controller));
        }
        listeners.forEach(l -> l.onPageCreated(lease));
        return lease;
    }

    @Override
    public void closePage(PageLease<P> lease, Optional<Throwable> error) {
        @SuppressWarnings("unchecked")
        BrowserController<B, P, L, O> controller = (BrowserController<B, P, L, O>) lease.controller();
        if (error.isPresent() && error.get() instanceof SessionException) {
            retireBrowserController(controller);
        }
        lease.markClosed();
        boolean pageClosed = false;
        try {
            controller.worker().run(() -> {
                for (BrowserPoolOptions.PageHook<B, P, L, O> hook : options.prePageCloseHooks()) {
                    hook.run(lease.page(), controller);
                }
                try {
                    controller.plugin().pageOps().close(lease.page());
                } catch (Exception e) {
                    log.debug("Could not close page.\nCause:{} (browser {})", e.getMessage(), controller.id());
                }
                return null;
            }, PAGE_CLOSE_TIMEOUT);
            pageClosed = true;
            for (BrowserPoolOptions.ControllerHook<B, P, L, O> hook : options.postPageCloseHooks()) {
                hook.run(lease.id(), controller);
            }
        } catch (Exception e) {
            log.warn("Closing a page failed, releasing it from the pool anyway.\nCause:{} (browser {}, page {})", e.getMessage(), controller.id(), lease.id());
        }
        if (!pageClosed) {
            retireBrowserController(controller);
        }
        controller.registerPageClosed(lease.page());
        pages.remove(lease.id());
        closeRetiredBrowserWithNoPages(controller);
        signalCapacityChange();
        listeners.forEach(l -> l.onPageClosed(lease));
    }

    @Override
    public BrowserCookies extractPageState(PageLease<P> lease) throws Exception {
        @SuppressWarnings("unchecked")
        BrowserController<B, P, L, O> controller = (BrowserController<B, P, L, O>) lease.controller();
        return new BrowserCookies(controller.getCookies(lease.page()));
    }

    @Override
    public void injectPageState(PageLease<P> lease, BrowserCookies state) throws Exception {
        @SuppressWarnings("unchecked")
        BrowserController<B, P, L, O> controller = (BrowserController<B, P, L, O>) lease.controller();
        controller.setCookies(lease.page(), state.cookies());
    }

    @Override
    public Optional<PageLease<P>> getPage(String id) {
        return Optional.ofNullable(pages.get(id));
    }

    // --- browsers ---

    private BrowserPlugin<B, P, L, O> pickBrowserPlugin() {
        long n = pageCounter.getAndIncrement();
        return options.plugins().get((int) (n % options.plugins().size()));
    }

    /**
     * An active, idle browser of the right plugin with page capacity and a matching proxy. A busy browser is never
     * picked: its worker is executing a handler, so it could not even create the page.
     */
    private Optional<BrowserController<B, P, L, O>> pickBrowserWithFreeCapacity(BrowserPlugin<B, P, L, O> plugin, Optional<String> proxyUrl) {
        return active.stream().filter(c -> {
            boolean hasCapacity = c.activePages() < options.maxOpenPagesPerBrowser();
            boolean correctPlugin = c.plugin() == plugin;
            boolean sameProxy = c.proxyUrl().equals(proxyUrl);
            boolean proxyOk = !c.launchContext().browserPerProxy() || (proxyUrl.isPresent() && sameProxy) || (proxyUrl.isEmpty() && c.proxyUrl().isEmpty());
            return correctPlugin && hasCapacity && proxyOk && !c.isBusy();
        }).findFirst();
    }

    public boolean hasFreeBrowserSlot() {
        return openBrowserCount() < options.maxOpenBrowsers();
    }

    private BrowserController<B, P, L, O> launchBrowser(String pageId, BrowserPlugin<B, P, L, O> plugin, Optional<L> launchOptions,
                                                        Optional<String> proxyUrl, boolean ignoreTls, Optional<Session> session) throws Exception {
        BrowserController<B, P, L, O> controller = plugin.createController();
        starting.add(controller);
        LaunchContext<L> context = plugin.createLaunchContext(pageId, proxyUrl, launchOptions);
        session.ifPresent(context::setSession);
        if (ignoreTls) {
            context.extras().put("ignoreTlsErrors", Boolean.TRUE);
        }
        try {
            for (BrowserPoolOptions.PreLaunchHook<L> hook : preLaunchHooks) {
                hook.run(pageId, context);
            }
            B browser = controller.worker().run(() -> plugin.launch(context, controller.worker()));
            controller.assignBrowser(browser, context);
        } catch (Exception err) {
            starting.remove(controller);
            controller.worker().closeNow();
            throw err;
        }
        log.debug("Launched new browser {}.", controller.id());
        controller.setProxyUrl(proxyUrl.orElse(null));
        try {
            for (BrowserPoolOptions.ControllerHook<B, P, L, O> hook : options.postLaunchHooks()) {
                hook.run(pageId, controller);
            }
        } catch (Exception err) {
            starting.remove(controller);
            scope.runDetached(() -> {
                controller.close();
                return null;
            });
            throw err;
        }
        controller.activate();
        starting.remove(controller);
        active.add(controller);
        listeners.forEach(l -> l.onBrowserLaunched(controller));
        return controller;
    }

    public void retireBrowserController(BrowserController<B, P, L, O> controller) {
        boolean wasStarting = starting.remove(controller);
        boolean wasActive = active.remove(controller);
        if (!wasStarting && !wasActive) {
            return;
        }
        retired.add(controller);
        signalCapacityChange();
        listeners.forEach(l -> l.onBrowserRetired(controller));
    }

    @Override
    @SuppressWarnings("unchecked")
    public void retireBrowserByPage(PageLease<P> lease) {
        retireBrowserController((BrowserController<B, P, L, O>) lease.controller());
    }

    @Override
    public void retireAllBrowsers() {
        List<BrowserController<B, P, L, O>> all = new ArrayList<>(starting);
        all.addAll(active);
        all.forEach(this::retireBrowserController);
    }

    @Override
    public void closeAllBrowsers() {
        List<Thread> threads = new ArrayList<>();
        for (BrowserController<B, P, L, O> c : allControllers()) {
            if (c.isActive()) {
                threads.add(Thread.startVirtualThread(c::close));
            }
        }
        for (Thread t : threads) {
            try {
                t.join(PROCESS_CLOSE_WAIT.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private static final Duration PROCESS_CLOSE_WAIT = Duration.ofSeconds(15);

    @Override
    public void releaseAllBrowsers() {
        closeAllBrowsers();
        for (BrowserController<B, P, L, O> c : allControllers()) {
            c.worker().close();
        }
        starting.clear();
        active.clear();
        retired.clear();
        pages.clear();
        signalCapacityChange();
    }

    @Override
    public void destroy() {
        destroyed = true;
        killer.cancel(false);
        retirer.cancel(false);
        releaseAllBrowsers();
        listeners.clear();
    }

    private Set<BrowserController<B, P, L, O>> allControllers() {
        Set<BrowserController<B, P, L, O>> all = new LinkedHashSet<>(starting);
        all.addAll(active);
        all.addAll(retired);
        return all;
    }

    private void retireInactiveBrowsers() {
        Instant cutoff = Instant.now().minus(options.retireInactiveBrowserAfter());
        for (BrowserController<B, P, L, O> c : active) {
            if (c.activePages() == 0 && c.lastPageOpenedAt().isBefore(cutoff)) {
                retireBrowserController(c);
            }
        }
    }

    private void closeInactiveRetiredBrowsers() {
        List<String> closedIds = new ArrayList<>();
        for (BrowserController<B, P, L, O> c : retired) {
            Duration sinceLastPage = Duration.between(c.lastPageOpenedAt(), Instant.now());
            boolean idle = sinceLastPage.compareTo(options.closeInactiveBrowserAfter()) >= 0;
            boolean empty = c.activePages() == 0;
            if (idle || empty) {
                log.debug("Closing retired browser {}.", c.id());
                c.close();
                retired.remove(c);
                closedIds.add(c.id());
            }
        }
        if (!closedIds.isEmpty()) {
            log.debug("Closed retired browsers: {}", closedIds);
            signalCapacityChange();
        }
    }

    private void closeRetiredBrowserWithNoPages(BrowserController<B, P, L, O> controller) {
        if (controller.activePages() == 0 && retired.contains(controller)) {
            scope.scheduler().schedule(() -> {
                if (retired.remove(controller)) {
                    log.debug("Closing retired browser {} because it has no active pages", controller.id());
                    controller.close();
                    signalCapacityChange();
                }
            }, PAGE_CLOSE_KILL_DELAY.toMillis(), TimeUnit.MILLISECONDS);
        }
    }

    private void awaitCapacityChange() throws InterruptedException {
        capacityLock.lock();
        try {
            capacityChanged.await(SLOT_POLL_INTERVAL.toMillis(), TimeUnit.MILLISECONDS);
        } finally {
            capacityLock.unlock();
        }
    }

    private void signalCapacityChange() {
        capacityLock.lock();
        try {
            capacityChanged.signalAll();
        } finally {
            capacityLock.unlock();
        }
    }

    // --- fingerprints ---

    private void fingerprintPreLaunchHook(String pageId, LaunchContext<L> context) {
        if (context.isRemote()) {
            return;
        }
        Optional<Session> session = context.session();
        Optional<String> cacheKey = session.map(Session::id).or(context::proxyUrl);
        Fingerprint fingerprint = cacheKey.flatMap(k -> fingerprintCache.flatMap(c -> c.get(k))).orElseGet(() -> {
            long seed = cacheKey.map(k -> (long) k.hashCode()).orElseGet(() -> Double.doubleToLongBits(Math.random()));
            Fingerprint fp = fingerprintProvider.orElseThrow().generate(context.plugin().browserName(), session.flatMap(Session::fingerprint), seed);
            cacheKey.ifPresent(k -> fingerprintCache.ifPresent(c -> c.put(k, fp)));
            return fp;
        });
        context.setFingerprint(fingerprint);
        if (!context.useIncognitoPages()) {
            @SuppressWarnings("unchecked")
            BrowserPlugin<B, P, L, O> plugin = (BrowserPlugin<B, P, L, O>) context.plugin();
            plugin.applyFingerprintToLaunchOptions(context, fingerprint);
        }
    }

    private Optional<O> fingerprintPrePageCreateHook(String pageId, BrowserController<B, P, L, O> controller, Optional<O> pageOptions) {
        LaunchContext<L> context = controller.launchContext();
        if (context.isRemote() || context.fingerprint().isEmpty() || !context.useIncognitoPages() || pageOptions.isEmpty()) {
            return pageOptions;
        }
        return Optional.ofNullable(controller.plugin().applyFingerprintToPageOptions(pageOptions.get(), context.fingerprint().get()));
    }

    private void fingerprintPostPageCreateHook(P page, BrowserController<B, P, L, O> controller) throws Exception {
        LaunchContext<L> context = controller.launchContext();
        if (context.isRemote() || context.fingerprint().isEmpty() || context.fingerprintInjected()) {
            return;
        }
        controller.injectFingerprint(page, context.fingerprint().get());
        if (!context.useIncognitoPages()) {
            context.markFingerprintInjected();
        }
    }

    @Override
    public void addListener(BrowserPoolListener<P> listener) {
        listeners.add(listener);
    }

    @Override
    public void removeListener(BrowserPoolListener<P> listener) {
        listeners.remove(listener);
    }
}
