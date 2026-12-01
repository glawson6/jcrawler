package net.taptech.jcrawler.playwright;

import com.microsoft.playwright.Page;
import net.taptech.jcrawler.browser.pool.Fingerprint;
import net.taptech.jcrawler.core.Json;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Makes a page report a {@link Fingerprint}: an init script overriding the navigator and screen properties, and
 * matching extra HTTP headers. Replaces Crawlee's fingerprint-injector.
 */
public final class PlaywrightFingerprintInjector {

    private static final Pattern CHROME_VERSION = Pattern.compile("(?:Chrome|CriOS|Edg)/(\\d+)");

    private PlaywrightFingerprintInjector() {
    }

    /** Attaches the fingerprint to the page's context (future pages) and the page itself, plus the headers. */
    public static void attach(Page page, Fingerprint fingerprint) {
        String script = initScript(fingerprint);
        page.context().addInitScript(script);
        page.addInitScript(script);
        Map<String, String> headers = headersFor(fingerprint);
        if (!headers.isEmpty()) {
            page.setExtraHTTPHeaders(headers);
        }
    }

    /** The fingerprint's headers minus the ones the browser must own. */
    public static Map<String, String> headersFor(Fingerprint fingerprint) {
        Map<String, String> headers = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : fingerprint.headers().entrySet()) {
            String name = e.getKey().toLowerCase(Locale.ROOT);
            if (name.equals("user-agent") || name.equals("host") || name.equals("content-length") || name.equals("cookie")
                    || name.equals("accept-encoding") || name.equals("connection")) {
                continue;
            }
            headers.put(e.getKey(), e.getValue());
        }
        return headers;
    }

    /** JavaScript run before any page script; every override is wrapped so a failure never breaks the page. */
    public static String initScript(Fingerprint fp) {
        StringBuilder sb = new StringBuilder();
        sb.append("(() => {\n");
        sb.append("  const define = (obj, prop, value) => { try { Object.defineProperty(obj, prop, { get: () => value, configurable: true }); } catch (e) {} };\n");
        sb.append("  const nav = Navigator.prototype;\n");
        sb.append("  define(nav, 'userAgent', ").append(js(fp.userAgent())).append(");\n");
        sb.append("  define(nav, 'appVersion', ").append(js(stripMozilla(fp.userAgent()))).append(");\n");
        sb.append("  define(nav, 'platform', ").append(js(fp.platform())).append(");\n");
        sb.append("  define(nav, 'languages', Object.freeze(").append(Json.stringify(fp.languages())).append("));\n");
        sb.append("  define(nav, 'language', ").append(js(fp.languages().get(0))).append(");\n");
        sb.append("  define(nav, 'hardwareConcurrency', ").append(fp.hardwareConcurrency()).append(");\n");
        sb.append("  define(nav, 'webdriver', false);\n");
        fp.vendor().ifPresent(v -> sb.append("  define(nav, 'vendor', ").append(js(v)).append(");\n"));
        if (fp.isChromium()) {
            sb.append("  define(nav, 'deviceMemory', ").append(fp.deviceMemory()).append(");\n");
            Matcher m = CHROME_VERSION.matcher(fp.userAgent());
            if (m.find()) {
                String major = m.group(1);
                boolean mobile = fp.device().equalsIgnoreCase("mobile");
                String platform = uaDataPlatform(fp.operatingSystem());
                sb.append("  const brands = [{ brand: 'Not_A Brand', version: '8' }, { brand: 'Chromium', version: ").append(js(major)).append(" }, { brand: ")
                        .append(fp.browserName().equals("edge") ? "'Microsoft Edge'" : "'Google Chrome'").append(", version: ").append(js(major)).append(" }];\n");
                sb.append("  const uaData = { brands, mobile: ").append(mobile).append(", platform: ").append(js(platform))
                        .append(", toJSON() { return { brands, mobile: ").append(mobile).append(", platform: ").append(js(platform)).append(" }; },\n");
                sb.append("    getHighEntropyValues: async () => ({ brands, mobile: ").append(mobile).append(", platform: ").append(js(platform))
                        .append(", architecture: 'x86', bitness: '64', model: '', platformVersion: '', uaFullVersion: ").append(js(major + ".0.0.0")).append(" }) };\n");
                sb.append("  define(nav, 'userAgentData', uaData);\n");
            }
        }
        sb.append("  const scr = Screen.prototype;\n");
        sb.append("  define(scr, 'width', ").append(fp.screenWidth()).append(");\n");
        sb.append("  define(scr, 'height', ").append(fp.screenHeight()).append(");\n");
        sb.append("  define(scr, 'availWidth', ").append(fp.screenWidth()).append(");\n");
        sb.append("  define(scr, 'availHeight', ").append(fp.screenHeight()).append(");\n");
        sb.append("})();\n");
        return sb.toString();
    }

    private static String stripMozilla(String userAgent) {
        return userAgent.startsWith("Mozilla/") ? userAgent.substring("Mozilla/".length()) : userAgent;
    }

    private static String uaDataPlatform(String os) {
        String o = os == null ? "" : os.toLowerCase(Locale.ROOT);
        if (o.contains("win")) return "Windows";
        if (o.contains("mac")) return "macOS";
        if (o.contains("android")) return "Android";
        if (o.contains("ios")) return "iOS";
        return "Linux";
    }

    private static String js(String value) {
        return Json.stringify(value);
    }
}
