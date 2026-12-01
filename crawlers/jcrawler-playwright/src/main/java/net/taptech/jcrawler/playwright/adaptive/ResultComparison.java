package net.taptech.jcrawler.playwright.adaptive;

/** Outcome of comparing an HTTP-only attempt with a browser attempt. */
public enum ResultComparison {
    EQUAL, DIFFERENT, INCONCLUSIVE;

    public static ResultComparison of(boolean equal) {
        return equal ? EQUAL : DIFFERENT;
    }
}
