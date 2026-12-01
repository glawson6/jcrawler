package net.taptech.jcrawler.playwright.utils;

/** Options of {@link PlaywrightUtils#injectFile}: re-inject the file after every navigation. */
public record InjectFileOptions(boolean surviveNavigations) {
    public static InjectFileOptions defaults() {
        return new InjectFileOptions(false);
    }
}
