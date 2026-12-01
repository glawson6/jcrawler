package net.taptech.jcrawler.basic.session;

import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.core.Json;
import net.taptech.jcrawler.storage.RecoverableState;
import net.taptech.jcrawler.storage.StorageIdentifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

/**
 * Rotates, creates and persists {@link Session}s. Fills the pool up to {@code maxPoolSize}, then reuses sessions
 * according to the {@link SessionReuseStrategy}; unusable sessions are never handed out. State is persisted under
 * {@code CRAWLEE_SESSION_POOL_STATE_<id>} and only usable sessions are restored. Lazily initialised on first use.
 *
 * <p>Ported from packages/basic-crawler/src/internals/session-pool/session-pool.ts.
 */
public final class SessionPool implements net.taptech.jcrawler.session.SessionPool {

    private static final Logger LOG = LoggerFactory.getLogger(SessionPool.class);
    private static final AtomicInteger NEXT_ID = new AtomicInteger();
    public static final int MAX_POOL_SIZE = 1000;
    public static final String PERSIST_STATE_KEY = "CRAWLEE_SESSION_POOL_STATE";

    public record Options(
            Optional<String> id,
            int maxPoolSize,
            Session.Options sessionOptions,
            Optional<StorageIdentifier> persistStateKeyValueStore,
            Optional<String> persistStateKey,
            Optional<Function<Session.Options, Session>> createSessionFunction,
            SessionReuseStrategy sessionReuseStrategy,
            boolean persistenceEnabled) {

        public Options {
            if (maxPoolSize < 1) throw new IllegalArgumentException("maxPoolSize must be >= 1");
            sessionOptions = sessionOptions == null ? Session.Options.defaults() : sessionOptions;
            sessionReuseStrategy = sessionReuseStrategy == null ? SessionReuseStrategy.RANDOM : sessionReuseStrategy;
            id = id == null ? Optional.empty() : id;
            persistStateKeyValueStore = persistStateKeyValueStore == null ? Optional.empty() : persistStateKeyValueStore;
            persistStateKey = persistStateKey == null ? Optional.empty() : persistStateKey;
            createSessionFunction = createSessionFunction == null ? Optional.empty() : createSessionFunction;
        }

        public static Options defaults() {
            return builder().build();
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private String id;
            private int maxPoolSize = MAX_POOL_SIZE;
            private Session.Options sessionOptions = Session.Options.defaults();
            private StorageIdentifier persistStateKeyValueStore;
            private String persistStateKey;
            private Function<Session.Options, Session> createSessionFunction;
            private SessionReuseStrategy sessionReuseStrategy = SessionReuseStrategy.RANDOM;
            private boolean persistenceEnabled = true;

            public Builder id(String v) { id = v; return this; }
            public Builder maxPoolSize(int v) { maxPoolSize = v; return this; }
            public Builder sessionOptions(Session.Options v) { sessionOptions = v; return this; }
            public Builder persistStateKeyValueStore(StorageIdentifier v) { persistStateKeyValueStore = v; return this; }
            public Builder persistStateKey(String v) { persistStateKey = v; return this; }
            public Builder createSessionFunction(Function<Session.Options, Session> v) { createSessionFunction = v; return this; }
            public Builder sessionReuseStrategy(SessionReuseStrategy v) { sessionReuseStrategy = v; return this; }
            public Builder persistenceEnabled(boolean v) { persistenceEnabled = v; return this; }

            public Options build() {
                return new Options(Optional.ofNullable(id), maxPoolSize, sessionOptions, Optional.ofNullable(persistStateKeyValueStore),
                        Optional.ofNullable(persistStateKey), Optional.ofNullable(createSessionFunction), sessionReuseStrategy, persistenceEnabled);
            }
        }
    }

    /** Live state kept by the recoverable state. */
    static final class PoolState {
        final List<Session> sessions = new ArrayList<>();
    }

    /** Persisted record, Crawlee's {@code SessionPoolPersistedState}. */
    public record PersistedState(int usableSessionsCount, int retiredSessionsCount, List<SessionState> sessions) {
    }

    private final Options options;
    private final CrawlerScope scope;
    private final String id;
    private final String persistStateKey;
    private final Function<Session.Options, Session> createSession;
    private final RecoverableState<PoolState> state;
    private final Map<String, Session> sessionMap = new HashMap<>();
    private final ReentrantLock lock = new ReentrantLock();
    private boolean initialized;
    private int roundRobinIndex;

    public SessionPool(CrawlerScope scope) {
        this(Options.defaults(), scope);
    }

    public SessionPool(Options options, CrawlerScope scope) {
        this.options = options;
        this.scope = scope;
        this.id = options.id().orElseGet(() -> String.valueOf(NEXT_ID.getAndIncrement()));
        this.persistStateKey = options.persistStateKey().orElse(PERSIST_STATE_KEY + "_" + id);
        this.createSession = options.createSessionFunction().orElse(Session::new);
        RecoverableState.Builder<PoolState> b = RecoverableState.<PoolState>builder()
                .scope(scope)
                .persistStateKey(persistStateKey)
                .persistenceEnabled(options.persistenceEnabled())
                .defaultState(PoolState::new)
                .serialize(s -> Json.toPlain(buildPersistedState(((PoolState) s).sessions)))
                .deserialize(this::deserialize);
        options.persistStateKeyValueStore().ifPresent(b::keyValueStore);
        this.state = b.build();
        this.state.reset();
    }

    public String id() {
        return id;
    }

    public String persistStateKey() {
        return persistStateKey;
    }

    public SessionReuseStrategy sessionReuseStrategy() {
        return options.sessionReuseStrategy();
    }

    private PoolState deserialize(Object raw) {
        PoolState fresh = new PoolState();
        if (!(raw instanceof Map<?, ?> m) || !(m.get("sessions") instanceof List<?> list)) {
            throw new IllegalStateException("Expected a persisted session pool record with a `sessions` array");
        }
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> sm) || !(sm.get("createdAt") instanceof String) || !(sm.get("expiresAt") instanceof String)) {
                throw new IllegalStateException("Expected a persisted session with `createdAt` and `expiresAt` timestamps");
            }
            SessionState ss = Json.mapper().convertValue(sm, SessionState.class);
            Session recreated = invokeCreateSession(Optional.of(Session.optionsFrom(ss)));
            if (recreated.isUsable()) {
                fresh.sessions.add(recreated);
            }
        }
        LOG.debug("{} active sessions loaded from KeyValueStore", fresh.sessions.size());
        return fresh;
    }

    private void ensureInitialized() {
        lock.lock();
        try {
            if (initialized) {
                return;
            }
            state.initialize();
            sessionMap.clear();
            for (Session s : state.currentValue().sessions) {
                sessionMap.put(s.id(), s);
            }
            initialized = true;
        } finally {
            lock.unlock();
        }
    }

    public int usableSessionsCount() {
        ensureInitialized();
        lock.lock();
        try {
            return (int) state.currentValue().sessions.stream().filter(Session::isUsable).count();
        } finally {
            lock.unlock();
        }
    }

    public int retiredSessionsCount() {
        ensureInitialized();
        lock.lock();
        try {
            return (int) state.currentValue().sessions.stream().filter(s -> !s.isUsable()).count();
        } finally {
            lock.unlock();
        }
    }

    /** Adds a session with overridden options; a usable session with the same id is an error, an unusable one is replaced. */
    public Session addSession(Session.Options sessionOptions) {
        ensureInitialized();
        lock.lock();
        try {
            if (sessionOptions.id().isPresent()) {
                Session existing = sessionMap.get(sessionOptions.id().get());
                if (existing != null) {
                    if (existing.isUsable()) {
                        throw new IllegalStateException("Cannot add session with id '" + existing.id() + "' as it already exists in the pool");
                    }
                    removeSession(existing);
                }
            }
            if (!hasSpaceForSession()) {
                removeRetiredSessions();
            }
            Session session = invokeCreateSession(Optional.of(sessionOptions));
            LOG.debug("Adding new Session - {}", session.id());
            registerSession(session);
            return session;
        } finally {
            lock.unlock();
        }
    }

    /** Adds a ready-made session instance. */
    public void addSession(Session session) {
        ensureInitialized();
        lock.lock();
        try {
            Session existing = sessionMap.get(session.id());
            if (existing != null) {
                if (existing.isUsable()) {
                    throw new IllegalStateException("Cannot add session with id '" + session.id() + "' as it already exists in the pool");
                }
                removeSession(existing);
            }
            if (!hasSpaceForSession()) {
                removeRetiredSessions();
            }
            registerSession(session);
        } finally {
            lock.unlock();
        }
    }

    public Session newSession(Optional<Session.Options> sessionOptions) {
        ensureInitialized();
        lock.lock();
        try {
            Session session = invokeCreateSession(sessionOptions);
            registerSession(session);
            return session;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public Optional<net.taptech.jcrawler.session.Session> getSession() {
        return Optional.of(getPoolSession());
    }

    @Override
    public Optional<net.taptech.jcrawler.session.Session> getSession(String sessionId) {
        ensureInitialized();
        lock.lock();
        try {
            Session s = sessionMap.get(sessionId);
            return s != null && s.isUsable() ? Optional.of(s) : Optional.empty();
        } finally {
            lock.unlock();
        }
    }

    /** A usable session: a new one while there is room, otherwise one picked by the reuse strategy. */
    public Session getPoolSession() {
        ensureInitialized();
        lock.lock();
        try {
            Optional<Session> picked = pickSession();
            if (picked.isPresent()) {
                return picked.get();
            }
            if (hasSpaceForSession()) {
                return createAndRegister();
            }
            removeRetiredSessions();
            return createAndRegister();
        } finally {
            lock.unlock();
        }
    }

    /** Discards all sessions (the persisted record is left alone). */
    public void reset() {
        lock.lock();
        try {
            state.reset();
            sessionMap.clear();
            roundRobinIndex = 0;
        } finally {
            lock.unlock();
        }
    }

    /** Clears the persisted record; throws while persisting periodically (teardown first). */
    public void resetStore() {
        state.resetStore();
    }

    public PersistedState getState() {
        ensureInitialized();
        lock.lock();
        try {
            return buildPersistedState(state.currentValue().sessions);
        } finally {
            lock.unlock();
        }
    }

    public void persistState() {
        if (!options.persistenceEnabled()) {
            return;
        }
        ensureInitialized();
        try {
            state.persistState();
        } catch (RuntimeException e) {
            LOG.warn("Failed to persist the session pool state to {}: {}", persistStateKey, e.toString());
        }
    }

    /** Stops periodic persistence and persists once more; the next use initialises the pool again. */
    public void teardown() {
        lock.lock();
        try {
            if (!initialized) {
                return;
            }
            state.teardown();
            initialized = false;
        } finally {
            lock.unlock();
        }
    }

    // --- internals (caller holds the lock) ---

    private Session createAndRegister() {
        Session session = invokeCreateSession(Optional.empty());
        registerSession(session);
        LOG.debug("Created new Session - {}", session.id());
        return session;
    }

    private Session invokeCreateSession(Optional<Session.Options> perCall) {
        Session.Options.Builder b = options.sessionOptions().toBuilder();
        if (options.sessionOptions().fingerprint().isEmpty()) {
            b.fingerprint(SessionFingerprints.createDefault());
        }
        if (perCall.isPresent()) {
            Session.Options o = perCall.get();
            o.id().ifPresent(b::id);
            o.cookieJar().ifPresent(b::cookieJar);
            o.proxyInfo().ifPresent(b::proxyInfo);
            b.maxAge(o.maxAge());
            if (!o.userData().isEmpty()) {
                b.userData(o.userData());
            }
            b.maxErrorScore(o.maxErrorScore());
            b.errorScoreDecrement(o.errorScoreDecrement());
            o.createdAt().ifPresent(b::createdAt);
            o.expiresAt().ifPresent(b::expiresAt);
            b.usageCount(o.usageCount());
            b.errorScore(o.errorScore());
            b.maxUsageCount(o.maxUsageCount());
            b.retired(o.retired());
            o.fingerprint().ifPresent(b::fingerprint);
        }
        return createSession.apply(b.build());
    }

    private void registerSession(Session session) {
        state.currentValue().sessions.add(session);
        sessionMap.put(session.id(), session);
    }

    private void removeSession(Session session) {
        state.currentValue().sessions.remove(session);
        sessionMap.remove(session.id());
        LOG.debug("Removed Session - {}", session.id());
    }

    private void removeRetiredSessions() {
        List<Session> sessions = state.currentValue().sessions;
        for (Session s : new ArrayList<>(sessions)) {
            if (!s.isUsable()) {
                removeSession(s);
            }
        }
    }

    private boolean hasSpaceForSession() {
        return state.currentValue().sessions.size() < options.maxPoolSize();
    }

    private Optional<Session> pickSession() {
        List<Session> sessions = state.currentValue().sessions;
        SessionReuseStrategy strategy = options.sessionReuseStrategy();
        if (strategy != SessionReuseStrategy.USE_UNTIL_FAILURE && hasSpaceForSession()) {
            return Optional.empty();
        }
        if (strategy == SessionReuseStrategy.USE_UNTIL_FAILURE) {
            return sessions.stream().filter(Session::isUsable).findFirst();
        }
        if (sessions.isEmpty()) {
            return Optional.empty();
        }
        Session picked;
        if (strategy == SessionReuseStrategy.ROUND_ROBIN) {
            int index = roundRobinIndex % sessions.size();
            roundRobinIndex = index + 1;
            picked = sessions.get(index);
        } else {
            picked = sessions.get(ThreadLocalRandom.current().nextInt(sessions.size()));
        }
        return picked.isUsable() ? Optional.of(picked) : Optional.empty();
    }

    private PersistedState buildPersistedState(List<Session> sessions) {
        int usable = (int) sessions.stream().filter(Session::isUsable).count();
        List<SessionState> states = new ArrayList<>();
        for (Session s : sessions) {
            states.add(s.getState());
        }
        return new PersistedState(usable, sessions.size() - usable, states);
    }

    /** Snapshot for diagnostics. */
    public Map<String, Object> describe() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("usable", usableSessionsCount());
        m.put("retired", retiredSessionsCount());
        return m;
    }
}
