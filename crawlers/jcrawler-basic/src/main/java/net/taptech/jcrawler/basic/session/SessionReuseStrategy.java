package net.taptech.jcrawler.basic.session;

/**
 * How a full pool hands out sessions.
 *
 * <p>Ported from packages/basic-crawler/src/internals/session-pool/session-pool.ts ({@code SessionReuseStrategy}).
 */
public enum SessionReuseStrategy {
    /** Fill the pool, then pick a random usable session. */
    RANDOM("random"),
    /** Fill the pool, then cycle through sessions in order. */
    ROUND_ROBIN("round-robin"),
    /** Keep reusing the same session until it is retired. */
    USE_UNTIL_FAILURE("use-until-failure");

    private final String value;

    SessionReuseStrategy(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    public static SessionReuseStrategy fromValue(String value) {
        for (SessionReuseStrategy s : values()) {
            if (s.value.equals(value)) {
                return s;
            }
        }
        throw new IllegalArgumentException("Unknown session reuse strategy: " + value);
    }
}
