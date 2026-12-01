package net.taptech.jcrawler.basic.session;

import net.taptech.jcrawler.session.SessionFingerprint;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Realistic (browser, platform, device) combinations; a randomised default never produces a giveaway combination.
 *
 * <p>Ported from packages/basic-crawler/src/internals/session-pool/fingerprint.ts.
 */
public final class SessionFingerprints {

    public static final List<SessionFingerprint> PROFILES = List.of(
            SessionFingerprint.of("chrome", "windows", "desktop"),
            SessionFingerprint.of("firefox", "windows", "desktop"),
            SessionFingerprint.of("edge", "windows", "desktop"),
            SessionFingerprint.of("chrome", "macos", "desktop"),
            SessionFingerprint.of("firefox", "macos", "desktop"),
            SessionFingerprint.of("safari", "macos", "desktop"),
            SessionFingerprint.of("edge", "macos", "desktop"),
            SessionFingerprint.of("chrome", "linux", "desktop"),
            SessionFingerprint.of("firefox", "linux", "desktop"),
            SessionFingerprint.of("chrome", "android", "mobile"),
            SessionFingerprint.of("firefox", "android", "mobile"),
            SessionFingerprint.of("safari", "ios", "mobile"));

    private SessionFingerprints() {
    }

    /** A random realistic profile. */
    public static SessionFingerprint createDefault() {
        return PROFILES.get(ThreadLocalRandom.current().nextInt(PROFILES.size()));
    }

    /** A random realistic desktop profile for the host operating system. */
    public static SessionFingerprint createForHost() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String platform = os.contains("win") ? "windows" : os.contains("mac") ? "macos" : "linux";
        List<SessionFingerprint> candidates = PROFILES.stream()
                .filter(p -> p.platform().orElse("").equals(platform))
                .toList();
        return candidates.isEmpty() ? createDefault() : candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
    }
}
