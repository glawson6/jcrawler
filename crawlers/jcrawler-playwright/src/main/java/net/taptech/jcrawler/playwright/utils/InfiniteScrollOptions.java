package net.taptech.jcrawler.playwright.utils;

import java.time.Duration;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * Options of {@link PlaywrightUtils#infiniteScroll}. Zero durations mean "no limit" as in Crawlee
 * ({@code timeoutSecs}, {@code waitForSecs}); {@code maxScrollHeight} 0 means unlimited.
 */
public record InfiniteScrollOptions(
        Duration timeout,
        Duration waitFor,
        boolean scrollDownAndUp,
        Optional<String> buttonSelector,
        Optional<BooleanSupplier> stopScrollCallback,
        int maxScrollHeight) {

    public InfiniteScrollOptions {
        timeout = timeout == null ? Duration.ZERO : timeout;
        waitFor = waitFor == null ? Duration.ofSeconds(4) : waitFor;
        buttonSelector = buttonSelector == null ? Optional.empty() : buttonSelector;
        stopScrollCallback = stopScrollCallback == null ? Optional.empty() : stopScrollCallback;
        if (maxScrollHeight < 0) throw new IllegalArgumentException("maxScrollHeight must be >= 0");
    }

    public static InfiniteScrollOptions defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private Duration timeout = Duration.ZERO;
        private Duration waitFor = Duration.ofSeconds(4);
        private boolean scrollDownAndUp;
        private String buttonSelector;
        private BooleanSupplier stopScrollCallback;
        private int maxScrollHeight;

        public Builder timeout(Duration v) { timeout = v; return this; }
        public Builder waitFor(Duration v) { waitFor = v; return this; }
        public Builder scrollDownAndUp(boolean v) { scrollDownAndUp = v; return this; }
        public Builder buttonSelector(String v) { buttonSelector = v; return this; }
        public Builder stopScrollCallback(BooleanSupplier v) { stopScrollCallback = v; return this; }
        public Builder maxScrollHeight(int v) { maxScrollHeight = v; return this; }

        public InfiniteScrollOptions build() {
            return new InfiniteScrollOptions(timeout, waitFor, scrollDownAndUp, Optional.ofNullable(buttonSelector), Optional.ofNullable(stopScrollCallback), maxScrollHeight);
        }
    }
}
