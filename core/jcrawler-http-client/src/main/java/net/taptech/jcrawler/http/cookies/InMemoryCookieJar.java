package net.taptech.jcrawler.http.cookies;

import net.taptech.jcrawler.core.Json;
import net.taptech.jcrawler.utils.PublicSuffixList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * In-memory RFC 6265 cookie jar whose JSON form matches tough-cookie's {@code MemoryCookieStore}
 * serialization, so Crawlee session state round-trips.
 *
 * <p>Ported from tough-cookie semantics as used by packages/basic-crawler/src/internals/session-pool/session.ts.
 */
public final class InMemoryCookieJar implements CookieJar {

    private static final Logger LOG = LoggerFactory.getLogger(InMemoryCookieJar.class);
    static final String VERSION = "tough-cookie@5.1.2";
    private static final Set<String> SPECIAL_USE_DOMAINS = Set.of("local", "example", "invalid", "localhost", "test");

    private final List<Cookie> cookies = new ArrayList<>();
    private final PublicSuffixList psl;

    public InMemoryCookieJar() {
        this(PublicSuffixList.bundled());
    }

    public InMemoryCookieJar(PublicSuffixList psl) {
        this.psl = psl;
    }

    @Override
    public synchronized List<Cookie> getCookies(URI url) {
        String host = hostOf(url);
        if (host == null) {
            return List.of();
        }
        boolean secure = isSecure(url);
        String path = requestPath(url);
        Instant now = Instant.now();
        List<Cookie> matches = new ArrayList<>();
        for (int i = 0; i < cookies.size(); i++) {
            Cookie c = cookies.get(i);
            if (c.isExpired(now)) {
                continue;
            }
            if (c.secure() && !secure) {
                continue;
            }
            if (!domainMatches(c, host)) {
                continue;
            }
            if (!pathMatches(path, c.path())) {
                continue;
            }
            Cookie touched = c.toBuilder().lastAccessed(now).build();
            cookies.set(i, touched);
            matches.add(touched);
        }
        matches.sort(Comparator.comparingInt((Cookie c) -> c.path().length()).reversed().thenComparing(Cookie::creation));
        return matches;
    }

    @Override
    public synchronized String getCookieString(URI url) {
        StringBuilder sb = new StringBuilder();
        for (Cookie c : getCookies(url)) {
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(c.cookieString());
        }
        return sb.toString();
    }

    @Override
    public void setCookie(String setCookieHeader, URI url) {
        Optional<Cookie> parsed = CookieParser.parseSetCookie(setCookieHeader);
        if (parsed.isEmpty()) {
            LOG.debug("Ignoring unparseable Set-Cookie header: {}", setCookieHeader);
            return;
        }
        setCookie(parsed.get(), url);
    }

    @Override
    public synchronized void setCookie(Cookie cookie, URI url) {
        String host = hostOf(url);
        if (host == null) {
            return;
        }
        Cookie.Builder b = cookie.toBuilder();
        if (cookie.domain().isPresent() && !cookie.hostOnly()) {
            String domain = cookie.domain().get().toLowerCase(Locale.ROOT);
            if (!domainMatches(host, domain)) {
                LOG.debug("Rejecting cookie {} whose domain {} does not match host {}", cookie.key(), domain, host);
                return;
            }
            if (isPublicSuffix(domain) && !host.equals(domain)) {
                LOG.debug("Rejecting cookie {} with public-suffix domain {}", cookie.key(), domain);
                return;
            }
            b.domain(domain).hostOnly(false);
        } else {
            b.domain(host).hostOnly(true);
        }
        if (cookie.pathIsDefault() || cookie.path() == null || !cookie.path().startsWith("/")) {
            b.path(defaultPath(url)).pathIsDefault(true);
        }
        putCookie(b.build());
    }

    @Override
    public synchronized void putCookie(Cookie cookie) {
        String domain = cookie.domain().orElse("");
        for (int i = 0; i < cookies.size(); i++) {
            Cookie c = cookies.get(i);
            if (c.key().equals(cookie.key()) && c.domain().orElse("").equals(domain) && c.path().equals(cookie.path())) {
                // RFC 6265 5.3 step 11: keep the original creation time
                cookies.set(i, cookie.toBuilder().creation(c.creation()).build());
                return;
            }
        }
        cookies.add(cookie);
    }

    @Override
    public synchronized List<Cookie> allCookies() {
        return List.copyOf(cookies);
    }

    @Override
    public synchronized void removeExpired() {
        Instant now = Instant.now();
        cookies.removeIf(c -> c.isExpired(now));
    }

    @Override
    public synchronized void clear() {
        cookies.clear();
    }

    @Override
    public synchronized CookieJar copy() {
        InMemoryCookieJar jar = new InMemoryCookieJar(psl);
        jar.cookies.addAll(cookies);
        return jar;
    }

    @Override
    public synchronized Map<String, Object> toJson() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("version", VERSION);
        out.put("storeType", "MemoryCookieStore");
        out.put("rejectPublicSuffixes", true);
        out.put("enableLooseMode", false);
        out.put("allowSpecialUseDomain", true);
        out.put("prefixSecurity", "silent");
        List<Map<String, Object>> list = new ArrayList<>();
        for (Cookie c : cookies) {
            list.add(toJson(c));
        }
        out.put("cookies", list);
        return out;
    }

    static Map<String, Object> toJson(Cookie c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", c.key());
        m.put("value", c.value());
        if (c.expires().isPresent()) {
            m.put("expires", Json.ISO_MILLIS.format(c.expires().get()));
        }
        if (c.maxAge().isPresent()) {
            m.put("maxAge", c.maxAge().get());
        }
        m.put("domain", c.domain().orElse(null));
        m.put("path", c.path());
        if (c.secure()) {
            m.put("secure", true);
        }
        if (c.httpOnly()) {
            m.put("httpOnly", true);
        }
        m.put("extensions", List.of());
        m.put("hostOnly", c.hostOnly());
        m.put("pathIsDefault", c.pathIsDefault());
        m.put("creation", Json.ISO_MILLIS.format(c.creation()));
        m.put("lastAccessed", Json.ISO_MILLIS.format(c.lastAccessed()));
        if (c.sameSite().isPresent()) {
            m.put("sameSite", c.sameSite().get());
        }
        return m;
    }

    // --- matching helpers (RFC 6265 section 5.1) ---

    static String hostOf(URI url) {
        String host = url.getHost();
        return host == null ? null : stripTrailingDot(host.toLowerCase(Locale.ROOT));
    }

    private static String stripTrailingDot(String host) {
        return host.endsWith(".") && host.length() > 1 ? host.substring(0, host.length() - 1) : host;
    }

    static boolean isSecure(URI url) {
        String s = url.getScheme();
        return "https".equalsIgnoreCase(s) || "wss".equalsIgnoreCase(s);
    }

    static String requestPath(URI url) {
        String p = url.getRawPath();
        return p == null || p.isEmpty() ? "/" : p;
    }

    /** RFC 6265 section 5.1.4 default-path. */
    static String defaultPath(URI url) {
        String p = requestPath(url);
        if (!p.startsWith("/")) {
            return "/";
        }
        int last = p.lastIndexOf('/');
        if (last <= 0) {
            return "/";
        }
        return p.substring(0, last);
    }

    private boolean domainMatches(Cookie c, String host) {
        String domain = c.domain().orElse(null);
        if (domain == null) {
            return false;
        }
        if (c.hostOnly()) {
            return host.equals(domain);
        }
        return domainMatches(host, domain);
    }

    /** RFC 6265 section 5.1.3 domain-match. */
    static boolean domainMatches(String host, String domain) {
        if (host.equals(domain)) {
            return true;
        }
        if (isIpAddress(host)) {
            return false;
        }
        return host.endsWith("." + domain);
    }

    /** RFC 6265 section 5.1.4 path-match. */
    static boolean pathMatches(String requestPath, String cookiePath) {
        if (requestPath.equals(cookiePath)) {
            return true;
        }
        if (requestPath.startsWith(cookiePath)) {
            if (cookiePath.endsWith("/")) {
                return true;
            }
            return requestPath.length() > cookiePath.length() && requestPath.charAt(cookiePath.length()) == '/';
        }
        return false;
    }

    private boolean isPublicSuffix(String domain) {
        if (SPECIAL_USE_DOMAINS.contains(domain)) {
            return false;
        }
        if (isIpAddress(domain)) {
            return false;
        }
        return psl.registrableDomain(domain).isEmpty();
    }

    static boolean isIpAddress(String host) {
        if (host.indexOf(':') >= 0) {
            return true;
        }
        return host.matches("\\d{1,3}(\\.\\d{1,3}){3}");
    }
}
