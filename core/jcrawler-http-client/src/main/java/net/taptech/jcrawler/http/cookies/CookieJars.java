package net.taptech.jcrawler.http.cookies;

import net.taptech.jcrawler.core.Json;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Factory and tough-cookie JSON import for {@link CookieJar} instances.
 */
public final class CookieJars {

    private CookieJars() {
    }

    public static CookieJar create() {
        return new InMemoryCookieJar();
    }

    public static CookieJar fromJson(String json) {
        if (json == null || json.isBlank()) {
            return create();
        }
        return fromJson(Json.lenientMapper().readValue(json, Map.class));
    }

    /** Accepts tough-cookie v4/v5 serialized jars ({@code {cookies:[...]}}) or a bare cookie array. */
    @SuppressWarnings("unchecked")
    public static CookieJar fromJson(Map<String, Object> json) {
        InMemoryCookieJar jar = new InMemoryCookieJar();
        if (json == null) {
            return jar;
        }
        Object raw = json.get("cookies");
        if (!(raw instanceof List<?> list)) {
            return jar;
        }
        for (Object o : list) {
            if (o instanceof Map<?, ?> m) {
                cookieFromJson((Map<String, Object>) m).ifPresent(jar::putCookie);
            }
        }
        return jar;
    }

    @SuppressWarnings("unchecked")
    public static Optional<Cookie> cookieFromJson(Map<String, Object> m) {
        Object key = m.get("key");
        if (!(key instanceof String k) || k.isEmpty()) {
            return Optional.empty();
        }
        Cookie.Builder b = Cookie.builder(k, str(m.get("value")));
        instant(m.get("expires")).ifPresent(b::expires);
        Object maxAge = m.get("maxAge");
        if (maxAge instanceof Number n) {
            b.maxAge(n.longValue());
        }
        Object domain = m.get("domain");
        if (domain instanceof String d && !d.isEmpty()) {
            b.domain(d.startsWith(".") ? d.substring(1) : d);
        }
        Object path = m.get("path");
        b.path(path instanceof String p && !p.isEmpty() ? p : "/");
        b.secure(Boolean.TRUE.equals(m.get("secure")));
        b.httpOnly(Boolean.TRUE.equals(m.get("httpOnly")));
        Object hostOnly = m.get("hostOnly");
        b.hostOnly(hostOnly instanceof Boolean ho ? ho : domain == null);
        b.pathIsDefault(Boolean.TRUE.equals(m.get("pathIsDefault")));
        Object sameSite = m.get("sameSite");
        if (sameSite instanceof String s && !s.isEmpty()) {
            b.sameSite(s);
        }
        Instant creation = instant(m.get("creation")).orElse(Instant.now());
        b.creation(creation);
        b.lastAccessed(instant(m.get("lastAccessed")).orElse(creation));
        return Optional.of(b.build());
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static Optional<Instant> instant(Object o) {
        if (o instanceof Number n) {
            return Optional.of(Instant.ofEpochMilli(n.longValue()));
        }
        if (o instanceof String s && !s.isBlank() && !s.equals("Infinity")) {
            try {
                return Optional.of(Instant.parse(s));
            } catch (RuntimeException e) {
                return CookieParser.parseDate(s);
            }
        }
        return Optional.empty();
    }
}
