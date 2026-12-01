package net.taptech.jcrawler.basic.facade;

import java.util.Locale;

/** What each dataset item carries besides {@code url}. */
public enum CrawlField {
    TITLE, TEXT, LINKS, HTML, SELECTED;

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static CrawlField parse(String value) {
        return valueOf(value.trim().toUpperCase(Locale.ROOT));
    }
}
