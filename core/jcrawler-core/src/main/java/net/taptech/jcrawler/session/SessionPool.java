package net.taptech.jcrawler.session;

import java.util.Optional;

/**
 * Source of sessions.
 *
 * <p>Ported from packages/types/src/session.ts ({@code ISessionPool}).
 */
public interface SessionPool {

    Optional<Session> getSession();

    Optional<Session> getSession(String sessionId);
}
