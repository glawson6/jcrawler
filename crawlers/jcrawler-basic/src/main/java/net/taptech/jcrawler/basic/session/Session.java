package net.taptech.jcrawler.basic.session;

import net.taptech.jcrawler.core.Json;
import net.taptech.jcrawler.http.cookies.CookieJar;
import net.taptech.jcrawler.http.cookies.CookieJars;
import net.taptech.jcrawler.proxy.ProxyInfo;
import net.taptech.jcrawler.session.SessionFingerprint;
import net.taptech.jcrawler.utils.Hashing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * A session: a user-like identity (cookies, proxy, fingerprint hints, user data) with a health score.
 * {@code markBad()} adds 1 to the error score, {@code markGood()} subtracts {@code errorScoreDecrement};
 * reaching {@code maxErrorScore} blocks the session. Retirement is terminal. Thread-safe.
 *
 * <p>Ported from packages/basic-crawler/src/internals/session-pool/session.ts.
 */
public final class Session implements net.taptech.jcrawler.session.Session {

    private static final Logger LOG = LoggerFactory.getLogger(Session.class);

    public record Options(
            Optional<String> id,
            Optional<CookieJar> cookieJar,
            Optional<ProxyInfo> proxyInfo,
            Duration maxAge,
            Map<String, Object> userData,
            double maxErrorScore,
            double errorScoreDecrement,
            Optional<Instant> createdAt,
            Optional<Instant> expiresAt,
            long usageCount,
            double errorScore,
            long maxUsageCount,
            boolean retired,
            Optional<SessionFingerprint> fingerprint) {

        public Options {
            userData = userData == null ? Map.of() : userData;
            if (maxAge == null || maxAge.isNegative()) throw new IllegalArgumentException("maxAge must be non-negative");
            if (maxErrorScore < 0 || errorScoreDecrement < 0 || usageCount < 0 || errorScore < 0 || maxUsageCount < 0) {
                throw new IllegalArgumentException("session counters must be non-negative");
            }
        }

        public static Options defaults() {
            return builder().build();
        }

        public static Builder builder() {
            return new Builder();
        }

        public Builder toBuilder() {
            Builder b = new Builder();
            b.id = id.orElse(null);
            b.cookieJar = cookieJar.orElse(null);
            b.proxyInfo = proxyInfo.orElse(null);
            b.maxAge = maxAge;
            b.userData = new LinkedHashMap<>(userData);
            b.maxErrorScore = maxErrorScore;
            b.errorScoreDecrement = errorScoreDecrement;
            b.createdAt = createdAt.orElse(null);
            b.expiresAt = expiresAt.orElse(null);
            b.usageCount = usageCount;
            b.errorScore = errorScore;
            b.maxUsageCount = maxUsageCount;
            b.retired = retired;
            b.fingerprint = fingerprint.orElse(null);
            return b;
        }

        public static final class Builder {
            private String id;
            private CookieJar cookieJar;
            private ProxyInfo proxyInfo;
            private Duration maxAge = Duration.ofSeconds(3000);
            private Map<String, Object> userData = new LinkedHashMap<>();
            private double maxErrorScore = 3;
            private double errorScoreDecrement = 0.5;
            private Instant createdAt;
            private Instant expiresAt;
            private long usageCount;
            private double errorScore;
            private long maxUsageCount = 50;
            private boolean retired;
            private SessionFingerprint fingerprint;

            public Builder id(String v) { id = v; return this; }
            public Builder cookieJar(CookieJar v) { cookieJar = v; return this; }
            public Builder proxyInfo(ProxyInfo v) { proxyInfo = v; return this; }
            public Builder maxAge(Duration v) { maxAge = v; return this; }
            public Builder userData(Map<String, Object> v) { userData = new LinkedHashMap<>(v); return this; }
            public Builder maxErrorScore(double v) { maxErrorScore = v; return this; }
            public Builder errorScoreDecrement(double v) { errorScoreDecrement = v; return this; }
            public Builder createdAt(Instant v) { createdAt = v; return this; }
            public Builder expiresAt(Instant v) { expiresAt = v; return this; }
            public Builder usageCount(long v) { usageCount = v; return this; }
            public Builder errorScore(double v) { errorScore = v; return this; }
            public Builder maxUsageCount(long v) { maxUsageCount = v; return this; }
            public Builder retired(boolean v) { retired = v; return this; }
            public Builder fingerprint(SessionFingerprint v) { fingerprint = v; return this; }

            public Options build() {
                return new Options(Optional.ofNullable(id), Optional.ofNullable(cookieJar), Optional.ofNullable(proxyInfo), maxAge,
                        userData, maxErrorScore, errorScoreDecrement, Optional.ofNullable(createdAt), Optional.ofNullable(expiresAt),
                        usageCount, errorScore, maxUsageCount, retired, Optional.ofNullable(fingerprint));
            }
        }
    }

    private final String id;
    private final Map<String, Object> userData;
    private final double maxErrorScore;
    private final double errorScoreDecrement;
    private final Instant createdAt;
    private final Instant expiresAt;
    private final long maxUsageCount;
    private final CookieJar cookieJar;
    private final Optional<ProxyInfo> proxyInfo;
    private volatile Optional<SessionFingerprint> fingerprint;
    private long usageCount;
    private double errorScore;
    private boolean retired;

    public Session() {
        this(Options.defaults());
    }

    public Session(Options o) {
        this.id = o.id().orElseGet(() -> "session_" + Hashing.randomObjectId(10));
        this.cookieJar = o.cookieJar().orElseGet(CookieJars::create);
        this.proxyInfo = o.proxyInfo();
        this.fingerprint = o.fingerprint();
        this.userData = new LinkedHashMap<>(o.userData());
        this.maxErrorScore = o.maxErrorScore();
        this.errorScoreDecrement = o.errorScoreDecrement();
        // millisecond precision like a JS Date, so persisted timestamps round-trip exactly
        this.createdAt = o.createdAt().orElseGet(Instant::now).truncatedTo(ChronoUnit.MILLIS);
        // anchored to createdAt so the documented createdAt + maxAge holds
        this.expiresAt = o.expiresAt().orElseGet(() -> createdAt.plus(o.maxAge())).truncatedTo(ChronoUnit.MILLIS);
        this.usageCount = o.usageCount();
        this.errorScore = o.errorScore();
        this.maxUsageCount = o.maxUsageCount();
        this.retired = o.retired();
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public CookieJar cookieJar() {
        return cookieJar;
    }

    @Override
    public Optional<ProxyInfo> proxyInfo() {
        return proxyInfo;
    }

    @Override
    public Optional<SessionFingerprint> fingerprint() {
        return fingerprint;
    }

    public void setFingerprint(SessionFingerprint fingerprint) {
        this.fingerprint = Optional.ofNullable(fingerprint);
    }

    @Override
    public Map<String, Object> userData() {
        return userData;
    }

    public synchronized double errorScore() { return errorScore; }
    public synchronized long usageCount() { return usageCount; }
    public double maxErrorScore() { return maxErrorScore; }
    public double errorScoreDecrement() { return errorScoreDecrement; }
    public Instant createdAt() { return createdAt; }
    public Instant expiresAt() { return expiresAt; }
    public long maxUsageCount() { return maxUsageCount; }
    public synchronized boolean retired() { return retired; }

    @Override
    public synchronized boolean isBlocked() {
        return errorScore >= maxErrorScore;
    }

    public boolean isExpired() {
        return !expiresAt.isAfter(Instant.now());
    }

    public synchronized boolean isMaxUsageCountReached() {
        return usageCount >= maxUsageCount;
    }

    @Override
    public synchronized boolean isUsable() {
        return !retired && !isBlocked() && !isExpired() && !isMaxUsageCountReached();
    }

    @Override
    public synchronized void markGood() {
        if (retired) {
            return;
        }
        usageCount++;
        if (errorScore > 0) {
            errorScore -= errorScoreDecrement;
        }
        maybeSelfRetire();
    }

    @Override
    public synchronized void markBad() {
        errorScore += 1;
        usageCount++;
        maybeSelfRetire();
    }

    /** Terminal: the session is never picked again and cannot be revived. */
    @Override
    public synchronized void retire() {
        if (retired && isBlocked()) {
            return;
        }
        errorScore += maxErrorScore;
        usageCount++;
        retired = true;
    }

    private void maybeSelfRetire() {
        if (!isUsable()) {
            retired = true;
        }
    }

    public String getCookieString(String url) {
        return cookieJar.getCookieString(URI.create(url));
    }

    public void setCookie(String rawCookie, String url) {
        try {
            cookieJar.setCookie(rawCookie, URI.create(url));
        } catch (RuntimeException e) {
            LOG.warn("Could not set cookie for {}: {}", url, e.getMessage());
        }
    }

    /** Persistable state, matching Crawlee's record. */
    public synchronized SessionState getState() {
        return new SessionState(id, cookieJar.toJson(), proxyInfo, new LinkedHashMap<>(userData), fingerprint, maxErrorScore,
                errorScoreDecrement, Json.ISO_MILLIS.format(expiresAt), Json.ISO_MILLIS.format(createdAt), usageCount,
                maxUsageCount, errorScore, retired);
    }

    /** Rebuilds options from a persisted record (the pool's factory turns them into a session). */
    public static Options optionsFrom(SessionState s) {
        Options.Builder b = Options.builder()
                .id(s.id())
                .cookieJar(s.cookieJar() == null ? CookieJars.create() : CookieJars.fromJson(s.cookieJar()))
                .userData(s.userData() == null ? Map.of() : s.userData())
                .maxErrorScore(s.maxErrorScore())
                .errorScoreDecrement(s.errorScoreDecrement())
                .createdAt(Instant.parse(s.createdAt()))
                .expiresAt(Instant.parse(s.expiresAt()))
                .usageCount(s.usageCount())
                .errorScore(s.errorScore())
                .maxUsageCount(s.maxUsageCount())
                .retired(s.retired());
        s.proxyInfo().ifPresent(b::proxyInfo);
        s.fingerprint().ifPresent(b::fingerprint);
        return b.build();
    }

    @Override
    public String toString() {
        return "Session[" + id + " usage=" + usageCount() + " errors=" + errorScore() + (retired() ? " retired" : "") + "]";
    }
}
