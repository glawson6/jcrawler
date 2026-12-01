package net.taptech.jcrawler.basic.facade;

/** How pages are fetched: plain HTTP (jsoup), a browser (Playwright), or adaptively switching between the two. */
public enum CrawlMode {
    HTTP, BROWSER, ADAPTIVE;

    public static CrawlMode parse(String value) {
        return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT).replace('-', '_'));
    }
}
