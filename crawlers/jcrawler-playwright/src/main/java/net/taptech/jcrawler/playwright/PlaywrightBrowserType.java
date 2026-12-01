package net.taptech.jcrawler.playwright;

import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Playwright;

import java.util.Locale;

/** The browsers Playwright can drive. */
public enum PlaywrightBrowserType {
    CHROMIUM, FIREFOX, WEBKIT;

    /** Playwright's own name of the browser ({@code chromium}, {@code firefox}, {@code webkit}). */
    public String browserName() {
        return name().toLowerCase(Locale.ROOT);
    }

    public BrowserType select(Playwright playwright) {
        return switch (this) {
            case CHROMIUM -> playwright.chromium();
            case FIREFOX -> playwright.firefox();
            case WEBKIT -> playwright.webkit();
        };
    }

    public static PlaywrightBrowserType parse(String value) {
        return valueOf(value.trim().toUpperCase(Locale.ROOT));
    }
}
