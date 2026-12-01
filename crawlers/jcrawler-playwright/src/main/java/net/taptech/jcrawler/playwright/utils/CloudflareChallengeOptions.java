package net.taptech.jcrawler.playwright.utils;

import java.time.Duration;

/** Options of {@link PlaywrightUtils#handleCloudflareChallenge}: how long to wait for the challenge and the poll interval. */
public record CloudflareChallengeOptions(Duration timeout, Duration sleep) {
    public CloudflareChallengeOptions {
        timeout = timeout == null ? Duration.ofSeconds(30) : timeout;
        sleep = sleep == null ? Duration.ofSeconds(1) : sleep;
    }

    public static CloudflareChallengeOptions defaults() {
        return new CloudflareChallengeOptions(null, null);
    }
}
