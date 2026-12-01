package net.taptech.jcrawler.request;

/** Grouping used by pacing signals. */
public enum PacingScope {
    HOSTNAME("hostname"),
    REGISTRABLE_DOMAIN("registrableDomain");

    private final String value;

    PacingScope(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }
}
