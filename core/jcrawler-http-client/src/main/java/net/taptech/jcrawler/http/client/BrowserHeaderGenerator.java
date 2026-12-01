package net.taptech.jcrawler.http.client;

import net.taptech.jcrawler.core.Json;
import net.taptech.jcrawler.http.HttpHeaders;
import net.taptech.jcrawler.session.SessionFingerprint;
import net.taptech.jcrawler.utils.url.Urls;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;

/**
 * Generates consistent, browser-like request headers from a curated profile table, deterministically
 * per {@code (fingerprint hint, seed)} so a session keeps one identity. Replaces got-scraping's
 * header-generator / impit's header emulation; TLS-level impersonation is out of scope.
 *
 * <p>Ported from the header behaviour of packages/impit-client/src/index.ts.
 */
public final class BrowserHeaderGenerator {

    private static final String RESOURCE = "/net/taptech/jcrawler/http/client/browser-profiles.json";
    private static final String CHROME_ACCEPT = "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8,application/signed-exchange;v=b3;q=0.7";
    private static final String FIREFOX_ACCEPT = "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/png,image/svg+xml,*/*;q=0.8";
    private static final String SAFARI_ACCEPT = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8";
    private static final List<String> DEFAULT_ENCODINGS = List.of("gzip", "deflate");

    private static volatile BrowserHeaderGenerator defaultInstance;

    private final List<BrowserProfile> profiles;

    public BrowserHeaderGenerator(List<BrowserProfile> profiles) {
        if (profiles == null || profiles.isEmpty()) {
            throw new IllegalArgumentException("profiles must not be empty");
        }
        this.profiles = List.copyOf(profiles);
    }

    /** Generator over the bundled profile table (lazily loaded, shared). */
    public static BrowserHeaderGenerator defaultGenerator() {
        BrowserHeaderGenerator g = defaultInstance;
        if (g == null) {
            synchronized (BrowserHeaderGenerator.class) {
                if (defaultInstance == null) {
                    defaultInstance = new BrowserHeaderGenerator(loadBundledProfiles());
                }
                g = defaultInstance;
            }
        }
        return g;
    }

    public static List<BrowserProfile> loadBundledProfiles() {
        try (InputStream in = BrowserHeaderGenerator.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Missing resource " + RESOURCE);
            }
            JsonNode root = Json.mapper().readTree(in);
            List<BrowserProfile> out = new ArrayList<>();
            for (JsonNode n : root) {
                out.add(new BrowserProfile(
                        n.get("browser").asString(),
                        n.get("family").asString(),
                        n.get("version").asInt(),
                        n.get("platform").asString(),
                        n.get("device").asString(),
                        n.get("userAgent").asString(),
                        text(n, "secChUa"),
                        text(n, "secChUaPlatform"),
                        text(n, "secChUaMobile"),
                        n.get("acceptLanguage").asString()));
            }
            return out;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Optional<String> text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() ? Optional.empty() : Optional.of(v.asString());
    }

    public List<BrowserProfile> profiles() {
        return profiles;
    }

    /** Picks a profile matching the hint (browser, platform, device); unknown browsers map to Chrome. */
    public BrowserProfile pick(Optional<SessionFingerprint> hint, long seed) {
        String browser = normalizeBrowser(hint.flatMap(SessionFingerprint::browser));
        Optional<String> platform = hint.flatMap(SessionFingerprint::platform).map(s -> s.toLowerCase(Locale.ROOT));
        Optional<String> device = hint.flatMap(SessionFingerprint::device).map(s -> s.toLowerCase(Locale.ROOT));
        List<BrowserProfile> candidates = filter(browser, platform, device);
        if (candidates.isEmpty()) {
            candidates = filter(browser, Optional.empty(), Optional.empty());
        }
        if (candidates.isEmpty()) {
            candidates = filter("chrome", Optional.empty(), Optional.empty());
        }
        if (candidates.isEmpty()) {
            candidates = profiles;
        }
        Random random = new Random(seed);
        return candidates.get(random.nextInt(candidates.size()));
    }

    private List<BrowserProfile> filter(String browser, Optional<String> platform, Optional<String> device) {
        List<BrowserProfile> out = new ArrayList<>();
        for (BrowserProfile p : profiles) {
            if (!p.browser().equals(browser)) {
                continue;
            }
            if (platform.isPresent() && !p.platform().equals(platform.get())) {
                continue;
            }
            if (device.isPresent() && !p.device().equals(device.get())) {
                continue;
            }
            out.add(p);
        }
        return out;
    }

    static String normalizeBrowser(Optional<String> browser) {
        String b = browser.map(s -> s.toLowerCase(Locale.ROOT)).orElse("chrome");
        return switch (b) {
            case "firefox", "safari", "edge", "chrome" -> b;
            default -> "chrome";
        };
    }

    public HttpHeaders generate(Optional<SessionFingerprint> hint, URI url, Optional<URI> referer, long seed) {
        return generate(hint, url, referer, seed, DEFAULT_ENCODINGS);
    }

    /** Generates headers in browser-typical order; {@code supportedEncodings} limits Accept-Encoding. */
    public HttpHeaders generate(Optional<SessionFingerprint> hint, URI url, Optional<URI> referer, long seed, List<String> supportedEncodings) {
        BrowserProfile p = pick(hint, seed);
        String site = secFetchSite(url, referer);
        String encoding = String.join(", ", supportedEncodings == null || supportedEncodings.isEmpty() ? DEFAULT_ENCODINGS : supportedEncodings);
        HttpHeaders h = new HttpHeaders();
        if (p.isChromium()) {
            p.secChUa().ifPresent(v -> h.set("sec-ch-ua", v));
            h.set("sec-ch-ua-mobile", p.secChUaMobile().orElse("?0"));
            p.secChUaPlatform().ifPresent(v -> h.set("sec-ch-ua-platform", v));
            h.set("upgrade-insecure-requests", "1");
            h.set("user-agent", p.userAgent());
            h.set("accept", CHROME_ACCEPT);
            h.set("sec-fetch-site", site);
            h.set("sec-fetch-mode", "navigate");
            h.set("sec-fetch-user", "?1");
            h.set("sec-fetch-dest", "document");
            h.set("accept-encoding", encoding);
            h.set("accept-language", p.acceptLanguage());
        } else if (p.isFirefox()) {
            h.set("user-agent", p.userAgent());
            h.set("accept", FIREFOX_ACCEPT);
            h.set("accept-language", p.acceptLanguage());
            h.set("accept-encoding", encoding);
            h.set("upgrade-insecure-requests", "1");
            h.set("sec-fetch-dest", "document");
            h.set("sec-fetch-mode", "navigate");
            h.set("sec-fetch-site", site);
            h.set("sec-fetch-user", "?1");
            h.set("priority", "u=0, i");
        } else {
            h.set("user-agent", p.userAgent());
            h.set("accept", SAFARI_ACCEPT);
            h.set("accept-language", p.acceptLanguage());
            h.set("accept-encoding", encoding);
            h.set("sec-fetch-site", site);
            h.set("sec-fetch-mode", "navigate");
            h.set("sec-fetch-dest", "document");
        }
        referer.ifPresent(r -> h.set("referer", r.toString()));
        return h;
    }

    static String secFetchSite(URI url, Optional<URI> referer) {
        if (referer.isEmpty()) {
            return "none";
        }
        URI r = referer.get();
        String hostA = url.getHost() == null ? "" : url.getHost().toLowerCase(Locale.ROOT);
        String hostB = r.getHost() == null ? "" : r.getHost().toLowerCase(Locale.ROOT);
        String schemeA = url.getScheme() == null ? "" : url.getScheme().toLowerCase(Locale.ROOT);
        String schemeB = r.getScheme() == null ? "" : r.getScheme().toLowerCase(Locale.ROOT);
        if (Objects.equals(schemeA, schemeB) && Objects.equals(hostA, hostB) && url.getPort() == r.getPort()) {
            return "same-origin";
        }
        if (Objects.equals(schemeA, schemeB) && Urls.registrableDomain(hostA).equals(Urls.registrableDomain(hostB))) {
            return "same-site";
        }
        return "cross-site";
    }
}
