package net.taptech.jcrawler.playwright;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.Cookie;
import com.microsoft.playwright.options.SameSiteAttribute;
import net.taptech.jcrawler.browser.pool.BrowserController;
import net.taptech.jcrawler.browser.pool.Fingerprint;
import net.taptech.jcrawler.http.cookies.BrowserCookie;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Controls one {@link PlaywrightBrowser}. All operations are invoked on the worker thread by the base class.
 *
 * <p>Ported from packages/browser-pool/src/playwright/playwright-controller.ts.
 */
public final class PlaywrightController extends BrowserController<PlaywrightBrowser, Page, PlaywrightLaunchOptions, Browser.NewPageOptions> {

    public PlaywrightController(PlaywrightPlugin plugin) {
        super(plugin);
    }

    @Override
    protected Page doNewPage(Optional<Browser.NewPageOptions> pageOptions) {
        Page page = browser().newPage(pageOptions);
        page.onClose(this::registerPageClosed);
        return page;
    }

    @Override
    protected void doClose() {
        browser().close();
    }

    @Override
    protected void doKill() {
        browser().close();
    }

    @Override
    protected List<BrowserCookie> doGetCookies(Page page) {
        List<BrowserCookie> out = new ArrayList<>();
        for (Cookie c : page.context().cookies()) {
            out.add(toBrowserCookie(c));
        }
        return out;
    }

    @Override
    protected void doSetCookies(Page page, List<BrowserCookie> cookies) {
        List<Cookie> converted = new ArrayList<>();
        for (BrowserCookie bc : cookies) {
            converted.add(toPlaywrightCookie(bc, page.url()));
        }
        if (!converted.isEmpty()) {
            page.context().addCookies(converted);
        }
    }

    @Override
    public void injectFingerprint(Page page, Fingerprint fingerprint) {
        PlaywrightFingerprintInjector.attach(page, fingerprint);
    }

    static BrowserCookie toBrowserCookie(Cookie c) {
        return new BrowserCookie(c.name, c.value, Optional.ofNullable(c.domain), Optional.ofNullable(c.path),
                Optional.ofNullable(c.expires).filter(e -> e >= 0), Boolean.TRUE.equals(c.httpOnly), Boolean.TRUE.equals(c.secure),
                Optional.ofNullable(c.sameSite).map(PlaywrightController::sameSiteName));
    }

    static Cookie toPlaywrightCookie(BrowserCookie bc, String pageUrl) {
        Cookie c = new Cookie(bc.name(), bc.value());
        if (bc.domain().isPresent()) {
            c.setDomain(bc.domain().get());
            c.setPath(bc.path().orElse("/"));
        } else if (pageUrl != null && !pageUrl.isBlank() && !pageUrl.startsWith("about:")) {
            c.setUrl(pageUrl);
        }
        bc.expires().ifPresent(c::setExpires);
        c.setHttpOnly(bc.httpOnly());
        c.setSecure(bc.secure());
        bc.sameSite().flatMap(PlaywrightController::parseSameSite).ifPresent(c::setSameSite);
        return c;
    }

    static String sameSiteName(SameSiteAttribute attribute) {
        String n = attribute.name().toLowerCase(Locale.ROOT);
        return Character.toUpperCase(n.charAt(0)) + n.substring(1);
    }

    static Optional<SameSiteAttribute> parseSameSite(String value) {
        try {
            return Optional.of(SameSiteAttribute.valueOf(value.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
