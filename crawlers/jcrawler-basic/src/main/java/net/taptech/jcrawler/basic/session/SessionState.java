package net.taptech.jcrawler.basic.session;

import net.taptech.jcrawler.proxy.ProxyInfo;
import net.taptech.jcrawler.session.SessionFingerprint;

import java.util.Map;
import java.util.Optional;

/**
 * Persisted form of a {@link Session}, matching Crawlee's {@code SessionState} JSON.
 *
 * <p>Ported from packages/types/src/session.ts ({@code SessionState}).
 */
public record SessionState(
        String id,
        Map<String, Object> cookieJar,
        Optional<ProxyInfo> proxyInfo,
        Map<String, Object> userData,
        Optional<SessionFingerprint> fingerprint,
        double maxErrorScore,
        double errorScoreDecrement,
        String expiresAt,
        String createdAt,
        long usageCount,
        long maxUsageCount,
        double errorScore,
        boolean retired) {
}
