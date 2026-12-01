package net.taptech.jcrawler.http.cookies;

import java.time.Instant;
import java.util.Optional;

/**
 * An RFC 6265 cookie as held by a {@link CookieJar}. Field names follow tough-cookie so that session
 * state round-trips with Crawlee.
 */
public record Cookie(
        String key,
        String value,
        Optional<Instant> expires,
        Optional<Long> maxAge,
        Optional<String> domain,
        String path,
        boolean secure,
        boolean httpOnly,
        boolean hostOnly,
        boolean pathIsDefault,
        Optional<String> sameSite,
        Instant creation,
        Instant lastAccessed) {

    public Cookie {
        if (key == null || key.isEmpty()) {
            throw new IllegalArgumentException("cookie key must not be empty");
        }
        value = value == null ? "" : value;
        expires = expires == null ? Optional.empty() : expires;
        maxAge = maxAge == null ? Optional.empty() : maxAge;
        domain = domain == null ? Optional.empty() : domain;
        path = path == null || path.isEmpty() ? "/" : path;
        sameSite = sameSite == null ? Optional.empty() : sameSite;
        creation = creation == null ? Instant.now() : creation;
        lastAccessed = lastAccessed == null ? creation : lastAccessed;
    }

    /** Effective expiry: Max-Age (relative to creation) takes precedence over Expires. */
    public Optional<Instant> effectiveExpiry() {
        if (maxAge.isPresent()) {
            return Optional.of(creation.plusSeconds(maxAge.get()));
        }
        return expires;
    }

    public boolean isExpired(Instant now) {
        return effectiveExpiry().map(e -> !e.isAfter(now)).orElse(false);
    }

    public String cookieString() {
        return key + "=" + value;
    }

    public static Builder builder(String key, String value) {
        return new Builder(key, value);
    }

    public Builder toBuilder() {
        Builder b = new Builder(key, value);
        b.expires = expires.orElse(null);
        b.maxAge = maxAge.orElse(null);
        b.domain = domain.orElse(null);
        b.path = path;
        b.secure = secure;
        b.httpOnly = httpOnly;
        b.hostOnly = hostOnly;
        b.pathIsDefault = pathIsDefault;
        b.sameSite = sameSite.orElse(null);
        b.creation = creation;
        b.lastAccessed = lastAccessed;
        return b;
    }

    public static final class Builder {
        private final String key;
        private String value;
        private Instant expires;
        private Long maxAge;
        private String domain;
        private String path = "/";
        private boolean secure;
        private boolean httpOnly;
        private boolean hostOnly;
        private boolean pathIsDefault;
        private String sameSite;
        private Instant creation;
        private Instant lastAccessed;

        Builder(String key, String value) {
            this.key = key;
            this.value = value;
        }

        public Builder value(String v) { value = v; return this; }
        public Builder expires(Instant v) { expires = v; return this; }
        public Builder maxAge(Long v) { maxAge = v; return this; }
        public Builder domain(String v) { domain = v; return this; }
        public Builder path(String v) { path = v; return this; }
        public Builder secure(boolean v) { secure = v; return this; }
        public Builder httpOnly(boolean v) { httpOnly = v; return this; }
        public Builder hostOnly(boolean v) { hostOnly = v; return this; }
        public Builder pathIsDefault(boolean v) { pathIsDefault = v; return this; }
        public Builder sameSite(String v) { sameSite = v; return this; }
        public Builder creation(Instant v) { creation = v; return this; }
        public Builder lastAccessed(Instant v) { lastAccessed = v; return this; }

        public Cookie build() {
            return new Cookie(key, value, Optional.ofNullable(expires), Optional.ofNullable(maxAge), Optional.ofNullable(domain),
                    path, secure, httpOnly, hostOnly, pathIsDefault, Optional.ofNullable(sameSite), creation, lastAccessed);
        }
    }
}
