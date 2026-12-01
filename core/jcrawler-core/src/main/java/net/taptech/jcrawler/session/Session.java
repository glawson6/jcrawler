package net.taptech.jcrawler.session;

import net.taptech.jcrawler.http.cookies.CookieJar;
import net.taptech.jcrawler.proxy.ProxyInfo;

import java.util.Map;
import java.util.Optional;

/**
 * A session: an identity (cookies, proxy, fingerprint hints) with a health score.
 *
 * <p>Ported from packages/types/src/session.ts ({@code ISession}).
 */
public interface Session {

    String id();

    CookieJar cookieJar();

    Optional<ProxyInfo> proxyInfo();

    Optional<SessionFingerprint> fingerprint();

    Map<String, Object> userData();

    boolean isUsable();

    boolean isBlocked();

    void markGood();

    void markBad();

    void retire();
}
