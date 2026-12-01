package net.taptech.jcrawler.browser.pool;

import net.taptech.jcrawler.session.SessionFingerprint;

import java.util.Optional;

/**
 * Produces fingerprints for new browsers. {@code hints} come from the session (browser, platform, device) and the
 * plugin ({@code browserName} the plugin drives); {@code seed} makes the choice deterministic per cache key.
 *
 * <p>Replaces Crawlee's fingerprint-generator.
 */
public interface FingerprintProvider {

    Fingerprint generate(String browserName, Optional<SessionFingerprint> hints, long seed);
}
