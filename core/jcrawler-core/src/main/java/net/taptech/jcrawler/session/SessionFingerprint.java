package net.taptech.jcrawler.session;

import java.util.Optional;

/**
 * Hints used to pick browser-like headers / fingerprints for a session.
 *
 * <p>Ported from packages/types/src/session.ts ({@code SessionFingerprint}).
 */
public record SessionFingerprint(Optional<String> browser, Optional<String> platform, Optional<String> device) {

    public static SessionFingerprint of(String browser, String platform, String device) {
        return new SessionFingerprint(Optional.ofNullable(browser), Optional.ofNullable(platform), Optional.ofNullable(device));
    }

    public static SessionFingerprint none() {
        return new SessionFingerprint(Optional.empty(), Optional.empty(), Optional.empty());
    }
}
