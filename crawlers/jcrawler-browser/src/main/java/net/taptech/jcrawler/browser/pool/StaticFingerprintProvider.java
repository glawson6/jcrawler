package net.taptech.jcrawler.browser.pool;

import net.taptech.jcrawler.http.HttpHeaders;
import net.taptech.jcrawler.http.client.BrowserHeaderGenerator;
import net.taptech.jcrawler.http.client.BrowserProfile;
import net.taptech.jcrawler.session.SessionFingerprint;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;

/**
 * Picks one of the bundled browser profiles (the same table the HTTP header generator uses) and derives screen,
 * viewport, hardware and header values from it. Deterministic for a given seed.
 */
public final class StaticFingerprintProvider implements FingerprintProvider {

    private static final int[][] DESKTOP_SCREENS = {{1920, 1080}, {1536, 864}, {1440, 900}, {1366, 768}, {2560, 1440}, {1680, 1050}};
    private static final int[][] MOBILE_SCREENS = {{390, 844}, {412, 915}, {375, 812}, {360, 800}};

    private final BrowserHeaderGenerator generator;

    public StaticFingerprintProvider() {
        this(BrowserHeaderGenerator.defaultGenerator());
    }

    public StaticFingerprintProvider(BrowserHeaderGenerator generator) {
        this.generator = generator;
    }

    @Override
    public Fingerprint generate(String browserName, Optional<SessionFingerprint> hints, long seed) {
        Optional<SessionFingerprint> effective = hints.filter(h -> h.browser().isPresent())
                .or(() -> Optional.of(new SessionFingerprint(Optional.of(toProfileBrowser(browserName)),
                        hints.flatMap(SessionFingerprint::platform), hints.flatMap(SessionFingerprint::device))));
        BrowserProfile profile = generator.pick(effective, seed);
        Random random = new Random(seed);
        boolean mobile = profile.device().equalsIgnoreCase("mobile");
        int[] screen = (mobile ? MOBILE_SCREENS : DESKTOP_SCREENS)[random.nextInt(mobile ? MOBILE_SCREENS.length : DESKTOP_SCREENS.length)];
        int viewportHeight = mobile ? screen[1] : Math.max(600, screen[1] - 120);
        HttpHeaders headers = generator.generate(effective, URI.create("https://example.com/"), Optional.empty(), seed);
        Map<String, String> headerMap = new LinkedHashMap<>(headers.toSingleValueMap());
        int cores = new int[]{4, 8, 8, 12, 16}[random.nextInt(5)];
        int memory = new int[]{4, 8, 8, 16}[random.nextInt(4)];
        String family = profile.family().toLowerCase(Locale.ROOT);
        Optional<String> vendor = family.contains("firefox") ? Optional.of("") : Optional.of(family.contains("safari") ? "Apple Computer, Inc." : "Google Inc.");
        return new Fingerprint(toFingerprintBrowser(profile), profile.platform().toLowerCase(Locale.ROOT), profile.device().toLowerCase(Locale.ROOT),
                profile.userAgent(), navigatorPlatform(profile), List.of("en-US", "en"), screen[0], screen[1], screen[0], viewportHeight,
                cores, memory, headerMap, vendor);
    }

    static String toProfileBrowser(String pluginBrowserName) {
        return switch (pluginBrowserName.toLowerCase(Locale.ROOT)) {
            case "firefox" -> "firefox";
            case "webkit", "safari" -> "safari";
            default -> "chrome";
        };
    }

    private static String toFingerprintBrowser(BrowserProfile profile) {
        String b = profile.browser().toLowerCase(Locale.ROOT);
        if (b.contains("firefox")) return "firefox";
        if (b.contains("safari")) return "safari";
        if (b.contains("edge")) return "edge";
        return "chrome";
    }

    private static String navigatorPlatform(BrowserProfile profile) {
        String p = profile.platform().toLowerCase(Locale.ROOT);
        if (p.contains("win")) return "Win32";
        if (p.contains("mac") || p.contains("ios")) return "MacIntel";
        if (p.contains("android")) return "Linux armv81";
        return "Linux x86_64";
    }
}
