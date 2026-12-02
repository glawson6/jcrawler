package net.taptech.jcrawler.playwright;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

/**
 * One launched browser together with the {@link Playwright} driver instance that owns it: either a
 * {@link Browser} whose pages are incognito contexts, or a persistent {@link BrowserContext} (a profile).
 * All methods must be called on the owning worker thread.
 *
 * <p>Ported from packages/browser-pool/src/playwright/playwright-browser.ts.
 */
public final class PlaywrightBrowser {

    private static final Logger LOG = LoggerFactory.getLogger(PlaywrightBrowser.class);

    private final Playwright playwright;
    private final Browser browser;
    private final BrowserContext persistentContext;
    private final String version;
    private final Optional<Path> temporaryUserDataDir;
    private final List<AutoCloseable> attachments = new CopyOnWriteArrayList<>();
    private volatile boolean closed;

    private PlaywrightBrowser(Playwright playwright, Browser browser, BrowserContext persistentContext, String version, Optional<Path> temporaryUserDataDir) {
        this.playwright = playwright;
        this.browser = browser;
        this.persistentContext = persistentContext;
        this.version = version;
        this.temporaryUserDataDir = temporaryUserDataDir;
    }

    public static PlaywrightBrowser incognito(Playwright playwright, Browser browser) {
        return new PlaywrightBrowser(playwright, browser, null, browser.version(), Optional.empty());
    }

    public static PlaywrightBrowser persistent(Playwright playwright, BrowserContext context, String version, Optional<Path> temporaryUserDataDir) {
        return new PlaywrightBrowser(playwright, null, context, version, temporaryUserDataDir);
    }

    public Playwright playwright() {
        return playwright;
    }

    /** Registers something to close together with the browser (e.g. a {@link LocalProxyForwarder}). */
    public PlaywrightBrowser attach(AutoCloseable closeable) {
        attachments.add(closeable);
        return this;
    }

    public List<AutoCloseable> attachments() {
        return List.copyOf(attachments);
    }

    public boolean isPersistent() {
        return persistentContext != null;
    }

    /** The underlying {@link Browser}; empty for a persistent context. */
    public Optional<Browser> browser() {
        return Optional.ofNullable(browser);
    }

    /** The persistent context; empty in incognito mode. */
    public Optional<BrowserContext> persistentContext() {
        return Optional.ofNullable(persistentContext);
    }

    public String version() {
        return version;
    }

    public boolean isConnected() {
        if (closed) {
            return false;
        }
        return browser != null ? browser.isConnected() : true;
    }

    /** Creates a page: a fresh incognito context in browser mode (options apply), or a tab of the persistent context. */
    public Page newPage(Optional<Browser.NewPageOptions> options) {
        if (persistentContext != null) {
            if (options.isPresent()) {
                throw new IllegalStateException("A new page can be created with provided context only when using incognito pages.");
            }
            return persistentContext.newPage();
        }
        return options.isPresent() ? browser.newPage(options.get()) : browser.newPage();
    }

    /** Closes the context or browser, then the Playwright driver; removes a temporary profile directory. */
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            if (persistentContext != null) {
                persistentContext.close();
            } else if (browser != null) {
                browser.close();
            }
        } finally {
            try {
                playwright.close();
            } catch (RuntimeException e) {
                LOG.debug("Closing Playwright failed: {}", e.toString());
            }
            temporaryUserDataDir.ifPresent(PlaywrightBrowser::deleteRecursively);
            for (AutoCloseable a : attachments) {
                try {
                    a.close();
                } catch (Exception e) {
                    LOG.debug("Closing browser attachment failed: {}", e.toString());
                }
            }
        }
    }

    static void deleteRecursively(Path dir) {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    LOG.debug("Could not delete {}: {}", p, e.toString());
                }
            });
        } catch (IOException e) {
            LOG.debug("Could not delete temporary profile {}: {}", dir, e.toString());
        }
    }
}
