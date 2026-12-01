package net.taptech.jcrawler.utils.blocked;

import java.util.ArrayList;
import java.util.List;

/**
 * Selectors and error fragments that indicate a crawler is being blocked.
 *
 * <p>Ported from {@code packages/utils/src/internals/blocked.ts}. All selectors are valid jsoup selectors
 * (verified by {@code BlockedSpec}); no rewrite was needed.
 */
public final class Blocked {

    public static final List<String> CLOUDFLARE_RETRY_CSS_SELECTORS = List.of(
            "#turnstile-wrapper iframe[src^=\"https://challenges.cloudflare.com\"]");

    /**
     * The AWS WAF interstitials: the JS challenge, served with a {@code 202} status, and the CAPTCHA it escalates
     * to, served with a {@code 405}. Matching the container as a direct child of {@code <body>} keeps regular
     * pages that load the AWS WAF integration scripts from matching.
     */
    public static final List<String> AWS_WAF_RETRY_CSS_SELECTORS = List.of(
            "html:has(head > script[src*=\".awswaf.com/\"][src$=\"/challenge.js\"]) > body > #challenge-container",
            "html:has(head > script[src*=\".awswaf.com/\"][src$=\"/captcha.js\"]) > body > #captcha-container");

    /** CSS selectors for elements that should trigger a retry, as the crawler is likely getting blocked. */
    public static final List<String> RETRY_CSS_SELECTORS = concat(
            CLOUDFLARE_RETRY_CSS_SELECTORS,
            AWS_WAF_RETRY_CSS_SELECTORS,
            List.of(
                    "div#infoDiv0 a[href*=\"//www.google.com/policies/terms/\"]",
                    "iframe[src*=\"_Incapsula_Resource\"]"));

    /**
     * Content of proxy errors that should trigger a retry, as the proxy is likely getting blocked or is
     * malfunctioning. The Node.js codes from Crawlee are kept, Java-side message fragments are appended.
     */
    public static final List<String> ROTATE_PROXY_ERRORS = List.of(
            "ECONNRESET",
            "ECONNREFUSED",
            "ERR_PROXY_CONNECTION_FAILED",
            "ERR_TUNNEL_CONNECTION_FAILED",
            "Proxy responded with",
            "Connection refused",
            "Connection reset",
            "tunnel",
            "Proxy");

    private Blocked() {
    }

    /** Whether an error message mentions a proxy failure that warrants rotating the proxy/session. */
    public static boolean isProxyError(String message) {
        if (message == null) {
            return false;
        }
        for (String fragment : ROTATE_PROXY_ERRORS) {
            if (message.contains(fragment)) {
                return true;
            }
        }
        return false;
    }

    @SafeVarargs
    private static List<String> concat(List<String>... lists) {
        List<String> all = new ArrayList<>();
        for (List<String> list : lists) {
            all.addAll(list);
        }
        return List.copyOf(all);
    }
}
