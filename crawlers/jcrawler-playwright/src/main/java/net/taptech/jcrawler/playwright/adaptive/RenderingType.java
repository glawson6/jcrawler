package net.taptech.jcrawler.playwright.adaptive;

import java.util.Locale;

/** How a page needs to be rendered: {@code clientOnly} (browser) or {@code static} (plain HTTP suffices). */
public enum RenderingType {
    CLIENT_ONLY("clientOnly"), STATIC("static");

    private final String value;

    RenderingType(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    public static RenderingType fromValue(String v) {
        for (RenderingType t : values()) {
            if (t.value.equals(v) || t.name().equalsIgnoreCase(v)) {
                return t;
            }
        }
        throw new IllegalArgumentException("Unknown rendering type: " + v + " (" + CLIENT_ONLY.value.toLowerCase(Locale.ROOT) + "|" + STATIC.value + ")");
    }
}
