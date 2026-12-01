package net.taptech.jcrawler.http;

import net.taptech.jcrawler.core.CancellationToken;
import net.taptech.jcrawler.core.TimeBudget;
import net.taptech.jcrawler.http.cookies.CookieJar;
import net.taptech.jcrawler.session.Session;

import java.time.Duration;
import java.util.Optional;

/**
 * Per-send options.
 *
 * <p>Ported from packages/types/src/http-client.ts ({@code SendRequestOptions}).
 */
public record SendOptions(
        Optional<Session> session,
        Optional<CookieJar> cookieJar,
        Optional<Duration> timeout,
        Optional<String> proxyUrl,
        boolean ignoreTlsErrors,
        Optional<TimeBudget> budget,
        CancellationToken cancel) {

    public SendOptions {
        session = session == null ? Optional.empty() : session;
        cookieJar = cookieJar == null ? Optional.empty() : cookieJar;
        timeout = timeout == null ? Optional.empty() : timeout;
        proxyUrl = proxyUrl == null ? Optional.empty() : proxyUrl;
        budget = budget == null ? Optional.empty() : budget;
        cancel = cancel == null ? CancellationToken.none() : cancel;
    }

    public static SendOptions none() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Effective deadline: the smaller of {@code timeout} and the budget's remaining time, if any. */
    public Optional<Duration> effectiveTimeout() {
        Optional<Duration> fromBudget = budget.filter(b -> !b.isUnbounded()).map(TimeBudget::remaining);
        if (timeout.isEmpty()) {
            return fromBudget;
        }
        if (fromBudget.isEmpty()) {
            return timeout;
        }
        return Optional.of(timeout.get().compareTo(fromBudget.get()) < 0 ? timeout.get() : fromBudget.get());
    }

    public static final class Builder {
        private Session session;
        private CookieJar cookieJar;
        private Duration timeout;
        private String proxyUrl;
        private boolean ignoreTlsErrors;
        private TimeBudget budget;
        private CancellationToken cancel;

        public Builder session(Session v) { session = v; return this; }
        public Builder cookieJar(CookieJar v) { cookieJar = v; return this; }
        public Builder timeout(Duration v) { timeout = v; return this; }
        public Builder proxyUrl(String v) { proxyUrl = v; return this; }
        public Builder ignoreTlsErrors(boolean v) { ignoreTlsErrors = v; return this; }
        public Builder budget(TimeBudget v) { budget = v; return this; }
        public Builder cancel(CancellationToken v) { cancel = v; return this; }

        public SendOptions build() {
            return new SendOptions(Optional.ofNullable(session), Optional.ofNullable(cookieJar), Optional.ofNullable(timeout),
                    Optional.ofNullable(proxyUrl), ignoreTlsErrors, Optional.ofNullable(budget), cancel);
        }
    }
}
