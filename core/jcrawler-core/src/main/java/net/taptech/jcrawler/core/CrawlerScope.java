package net.taptech.jcrawler.core;

import net.taptech.jcrawler.config.Configuration;
import net.taptech.jcrawler.errors.ServiceConflictException;
import net.taptech.jcrawler.events.EventManager;
import net.taptech.jcrawler.events.LocalEventManager;
import net.taptech.jcrawler.events.SystemInfoProbe;
import net.taptech.jcrawler.storage.DefaultStorageBackend;
import net.taptech.jcrawler.storage.StorageBackend;
import net.taptech.jcrawler.storage.StorageInstanceManager;
import net.taptech.jcrawler.storage.StorageTransactions;

import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The per-crawler service locator: configuration, storage backend, event manager, storage instance
 * cache, executors and clock. Instance-scoped (no static mutable singletons beyond the replaceable
 * {@link #global()} default) so several crawlers with different storage can coexist in one JVM.
 *
 * <p>Bound to the current thread with {@link #run} so static conveniences such as {@code Dataset.open()}
 * resolve the right scope; background work uses {@link #runDetached}, which also clears any bound
 * storage transaction (Crawlee's {@code withDirectStorageAccess}).
 *
 * <p>Ported from packages/core/src/service-locator.ts.
 */
public final class CrawlerScope implements AutoCloseable {

    private static final ThreadLocal<CrawlerScope> CURRENT = new ThreadLocal<>();
    private static final Object GLOBAL_LOCK = new Object();
    private static final AtomicInteger SCOPE_IDS = new AtomicInteger();
    private static CrawlerScope global;
    private static boolean globalResolved;

    private final int id = SCOPE_IDS.getAndIncrement();
    private final String name;
    private final Configuration configuration;
    private final Clock clock;
    private final ScheduledExecutorService scheduler;
    private final ExecutorService virtualExecutor;
    private final boolean ownsExecutors;
    private final StorageInstanceManager storages;
    private final SystemInfoProbe probe;
    private final Object lazyLock = new Object();
    private StorageBackend storageBackend;
    private boolean ownsStorageBackend;
    private EventManager eventManager;
    private boolean ownsEventManager;
    private final AtomicInteger crawlerCounter = new AtomicInteger();
    private volatile boolean closed;

    private CrawlerScope(Builder b) {
        this.name = b.name == null ? "scope-" + id : b.name;
        this.configuration = b.configuration != null ? b.configuration
                : (b.parent != null ? b.parent.configuration : Configuration.load());
        this.clock = b.clock != null ? b.clock : (b.parent != null ? b.parent.clock : Clock.systemUTC());
        if (b.parent != null && b.parent.scheduler != null && !b.ownExecutors) {
            this.scheduler = b.parent.scheduler;
            this.virtualExecutor = b.parent.virtualExecutor;
            this.ownsExecutors = false;
        } else {
            this.scheduler = Executors.newSingleThreadScheduledExecutor(daemonFactory("jcrawler-timer-" + id));
            this.virtualExecutor = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("jcrawler-task-", 0).factory());
            this.ownsExecutors = true;
        }
        this.storageBackend = b.storageBackend;
        this.ownsStorageBackend = false;
        if (this.storageBackend == null && b.parent != null && b.parent.storageBackend != null && b.configuration == null) {
            this.storageBackend = b.parent.storageBackend;
        }
        this.storages = this.storageBackend != null && b.parent != null && this.storageBackend == b.parent.storageBackend
                ? b.parent.storages : new StorageInstanceManager();
        this.eventManager = b.eventManager;
        if (this.eventManager == null && b.parent != null) {
            this.eventManager = b.parent.eventManager;
        }
        this.probe = b.parent != null && b.configuration == null ? b.parent.probe : new SystemInfoProbe(configuration);
    }

    private static ThreadFactory daemonFactory(String name) {
        return r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            return t;
        };
    }

    // --- global / current ---

    /** Lazily created process-wide default scope (configuration from env/files). */
    public static CrawlerScope global() {
        synchronized (GLOBAL_LOCK) {
            if (global == null) {
                global = builder().name("global").build();
            }
            globalResolved = true;
            return global;
        }
    }

    /** Replaces the global scope; refused once the current one has been handed out. */
    public static void setGlobal(CrawlerScope scope) {
        synchronized (GLOBAL_LOCK) {
            if (globalResolved && global != scope) {
                throw new ServiceConflictException("The global CrawlerScope was already resolved and cannot be replaced; "
                        + "configure it before any storage or crawler is created, or use CrawlerScope.resetGlobal() in tests.");
            }
            global = scope;
        }
    }

    /** Test hook: drops the global scope so the next {@link #global()} rebuilds it. */
    public static void resetGlobal() {
        synchronized (GLOBAL_LOCK) {
            CrawlerScope old = global;
            global = null;
            globalResolved = false;
            if (old != null) {
                old.close();
            }
        }
    }

    public static CrawlerScope current() {
        CrawlerScope s = CURRENT.get();
        return s != null ? s : global();
    }

    public static CrawlerScope currentOrNull() {
        return CURRENT.get();
    }

    public <T> T run(Callable<T> body) {
        CrawlerScope previous = CURRENT.get();
        CURRENT.set(this);
        try {
            return body.call();
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Exception e) {
            throw new TaskRunner.TaskFailedException(e);
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    public void run(Runnable body) {
        run(() -> {
            body.run();
            return null;
        });
    }

    /** Runs with this scope bound and no storage transaction bound. */
    public <T> T runDetached(Callable<T> body) {
        return run(() -> StorageTransactions.runWithout(body));
    }

    // --- services ---

    public String name() {
        return name;
    }

    public Configuration configuration() {
        return configuration;
    }

    public Clock clock() {
        return clock;
    }

    public ScheduledExecutorService scheduler() {
        return scheduler;
    }

    public ExecutorService virtualExecutor() {
        return virtualExecutor;
    }

    public StorageInstanceManager storages() {
        return storages;
    }

    public SystemInfoProbe systemInfoProbe() {
        return probe;
    }

    public StorageBackend storageBackend() {
        synchronized (lazyLock) {
            if (storageBackend == null) {
                storageBackend = DefaultStorageBackend.create(configuration);
                ownsStorageBackend = true;
            }
            return storageBackend;
        }
    }

    public EventManager eventManager() {
        synchronized (lazyLock) {
            if (eventManager == null) {
                eventManager = new LocalEventManager(virtualExecutor, scheduler, configuration, probe);
                ownsEventManager = true;
            }
            return eventManager;
        }
    }

    /** Next index for crawlers created in this scope (used for anonymous crawler ids). */
    public int nextCrawlerIndex() {
        return crawlerCounter.getAndIncrement();
    }

    public Optional<StorageBackend> storageBackendIfResolved() {
        synchronized (lazyLock) {
            return Optional.ofNullable(storageBackend);
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        synchronized (lazyLock) {
            if (ownsEventManager && eventManager != null) {
                eventManager.close();
            }
            if (ownsStorageBackend && storageBackend != null) {
                storageBackend.teardown();
            }
        }
        if (ownsExecutors) {
            scheduler.shutdownNow();
            virtualExecutor.shutdown();
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    /** A child scope inheriting unset services from this one. */
    public Builder child() {
        return new Builder().parent(this);
    }

    @Override
    public String toString() {
        return "CrawlerScope[" + name + "]";
    }

    public static final class Builder {
        private String name;
        private Configuration configuration;
        private StorageBackend storageBackend;
        private EventManager eventManager;
        private Clock clock;
        private CrawlerScope parent;
        private boolean ownExecutors;

        public Builder name(String v) { name = v; return this; }
        public Builder configuration(Configuration v) { configuration = Objects.requireNonNull(v); return this; }
        public Builder storageBackend(StorageBackend v) { storageBackend = v; return this; }
        public Builder eventManager(EventManager v) { eventManager = v; return this; }
        public Builder clock(Clock v) { clock = v; return this; }
        public Builder parent(CrawlerScope v) { parent = v; return this; }
        public Builder ownExecutors(boolean v) { ownExecutors = v; return this; }

        public CrawlerScope build() {
            return new CrawlerScope(this);
        }
    }
}
