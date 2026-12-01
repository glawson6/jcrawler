package net.taptech.jcrawler.utils.url;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import net.taptech.jcrawler.utils.PublicSuffixList;

/**
 * URL helpers.
 *
 * <p>Ported from {@code packages/utils/src/internals/url.ts}, {@code extract-urls.ts} and {@code general.ts}.
 */
public final class Urls {

    /** Reusable suffix for log messages explaining why a non-http(s) URL was rejected. */
    public static final String UNSUPPORTED_SCHEME_MESSAGE = "unsupported URL scheme (only http and https are allowed)";

    private static final String URL_HOST_PART =
            "https?://(www\\.)?([\\p{L}0-9]|[\\p{L}0-9][-\\p{L}\\p{M}0-9@:%._+~#=]{0,254}[\\p{L}\\p{M}0-9])"
                    + "\\.(xn--[a-z0-9-]{1,59}|[a-z]{2,63}|[\\p{L}\\p{M}]{2,63})(:\\d{1,5})?";

    /**
     * Default regular expression to match URLs in a string that may be plain text, JSON, CSV or other. It supports
     * common URL characters and does not support URLs containing commas or spaces. The URLs also may contain
     * Unicode letters (not symbols).
     */
    public static final Pattern URL_NO_COMMAS_REGEX = Pattern.compile(
            URL_HOST_PART + "(/[-\\p{L}\\p{M}0-9@:%_+.~#?&/=()'*]*)?",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);

    /**
     * Like {@link #URL_NO_COMMAS_REGEX} but also matching commas in the URL path and query.
     */
    public static final Pattern URL_WITH_COMMAS_REGEX = Pattern.compile(
            URL_HOST_PART + "(/[-\\p{L}\\p{M}0-9@:%_+,.~#?&/=()'*]*)?",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);

    private static final Pattern ABSOLUTE_SCHEME = Pattern.compile("^[a-z][a-z0-9+.-]*:", Pattern.CASE_INSENSITIVE);

    private Urls() {
    }

    /** Parses an absolute URL leniently; empty when it is not a valid absolute URL with a host. */
    public static Optional<URI> tryParse(String url) {
        if (url == null) {
            return Optional.empty();
        }
        String trimmed = url.trim();
        if (trimmed.isEmpty()) {
            return Optional.empty();
        }
        try {
            URI uri = new URI(trimmed);
            if (uri.getScheme() == null) {
                return Optional.empty();
            }
            return Optional.of(uri);
        } catch (URISyntaxException e) {
            try {
                URI uri = new URI(encodeLoosely(trimmed));
                if (uri.getScheme() == null) {
                    return Optional.empty();
                }
                return Optional.of(uri);
            } catch (URISyntaxException ignored) {
                return Optional.empty();
            }
        }
    }

    /** Whether the string starts with a URL scheme (port of the {@code is-absolute-url} check). */
    public static boolean isAbsolute(String href) {
        return href != null && ABSOLUTE_SCHEME.matcher(href).find();
    }

    /**
     * Resolves {@code href} against {@code baseUrl} and returns the absolute URL, or empty when the result is
     * not a valid URL. Port of {@code tryAbsoluteURL}.
     */
    public static Optional<String> tryAbsoluteUrl(String href, String baseUrl) {
        if (href == null) {
            return Optional.empty();
        }
        String trimmedHref = href.trim();
        try {
            if (baseUrl == null || baseUrl.isBlank()) {
                URI uri = new URI(encodeLoosely(trimmedHref));
                if (uri.getScheme() == null) {
                    return Optional.empty();
                }
                return Optional.of(uri.toString());
            }
            URI base = new URI(encodeLoosely(baseUrl.trim()));
            if (base.getScheme() == null) {
                return Optional.empty();
            }
            URI resolved = base.resolve(encodeLoosely(trimmedHref));
            if (resolved.getScheme() == null) {
                return Optional.empty();
            }
            return Optional.of(normalizeResolved(resolved));
        } catch (URISyntaxException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** Returns the URL when it uses http or https, otherwise empty. */
    public static Optional<String> filterUrl(String url) {
        Optional<URI> parsed = tryParse(url);
        if (parsed.isEmpty()) {
            return Optional.empty();
        }
        String scheme = parsed.get().getScheme().toLowerCase(Locale.ROOT);
        if ("http".equals(scheme) || "https".equals(scheme)) {
            return Optional.of(url.trim());
        }
        return Optional.empty();
    }

    /** Result of {@link #filterUrl(String, String, EnqueueStrategy)}. */
    public record FilterResult(boolean allowed, Optional<String> reason) {
        public static FilterResult ok() {
            return new FilterResult(true, Optional.empty());
        }

        public static FilterResult reject(String reason) {
            return new FilterResult(false, Optional.of(reason));
        }
    }

    /**
     * Checks whether {@code target} may be enqueued under {@code strategy} relative to {@code origin}: it must use
     * an http(s) scheme and match the strategy. On rejection, {@code reason} is a human-readable message.
     */
    public static FilterResult filterUrl(String target, String origin, EnqueueStrategy strategy) {
        Optional<URI> targetUri = tryParse(target);
        if (targetUri.isEmpty() || !isHttpScheme(targetUri.get())) {
            return FilterResult.reject(UNSUPPORTED_SCHEME_MESSAGE);
        }
        Optional<URI> originUri = tryParse(origin);
        if (originUri.isEmpty()) {
            return FilterResult.reject("invalid origin URL");
        }
        if (!strategy.matches(targetUri.get(), originUri.get())) {
            return FilterResult.reject("does not match enqueue strategy '" + strategy.value() + "'");
        }
        return FilterResult.ok();
    }

    public static boolean isHttpScheme(URI uri) {
        if (uri.getScheme() == null) {
            return false;
        }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        return "http".equals(scheme) || "https".equals(scheme);
    }

    /** The registrable domain of a hostname, or the hostname itself when there is none (IP, localhost). */
    public static String registrableDomain(String hostname) {
        if (hostname == null) {
            return "";
        }
        String normalized = EnqueueStrategy.normalizeHostname(hostname);
        return PublicSuffixList.bundled().registrableDomain(normalized).orElse(normalized);
    }

    /** {@code scheme://host[:port]} of a URI. */
    public static String origin(URI uri) {
        StringBuilder sb = new StringBuilder();
        sb.append(uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT)).append("://");
        sb.append(uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT));
        if (uri.getPort() != -1) {
            sb.append(':').append(uri.getPort());
        }
        return sb.toString();
    }

    /** Collects all URLs in an arbitrary string, line by line. Port of {@code extractUrls}. */
    public static List<String> extractUrls(String text, Pattern urlRegex) {
        List<String> result = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return result;
        }
        Pattern pattern = urlRegex == null ? URL_NO_COMMAS_REGEX : urlRegex;
        for (String line : text.split("\n", -1)) {
            Matcher matcher = pattern.matcher(line);
            while (matcher.find()) {
                result.add(matcher.group());
            }
        }
        return result;
    }

    public static List<String> extractUrls(String text) {
        return extractUrls(text, URL_NO_COMMAS_REGEX);
    }

    /**
     * Appends search parameters to a URL, replacing the original query entirely. A {@code null} value is
     * appended as an empty value. Port of {@code applySearchParams}.
     */
    public static String applySearchParams(String url, Map<String, String> params) {
        if (params == null) {
            return url;
        }
        String withoutQuery = url;
        String fragment = "";
        int hash = withoutQuery.indexOf('#');
        if (hash >= 0) {
            fragment = withoutQuery.substring(hash);
            withoutQuery = withoutQuery.substring(0, hash);
        }
        int question = withoutQuery.indexOf('?');
        if (question >= 0) {
            withoutQuery = withoutQuery.substring(0, question);
        }
        StringBuilder query = new StringBuilder();
        for (Map.Entry<String, String> entry : new LinkedHashMap<>(params).entrySet()) {
            if (query.length() > 0) {
                query.append('&');
            }
            query.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8));
            query.append('=');
            query.append(URLEncoder.encode(entry.getValue() == null ? "" : entry.getValue(), StandardCharsets.UTF_8));
        }
        return query.length() == 0 ? withoutQuery + fragment : withoutQuery + "?" + query + fragment;
    }

    /**
     * Percent-encodes characters that {@link URI} rejects but browsers accept (spaces, quotes, braces, non-ASCII),
     * leaving existing percent-escapes and reserved characters alone.
     */
    public static String encodeLoosely(String url) {
        StringBuilder sb = new StringBuilder(url.length() + 16);
        for (int i = 0; i < url.length(); ) {
            int cp = url.codePointAt(i);
            i += Character.charCount(cp);
            if (cp <= 0x20 || cp == 0x7f || cp == '"' || cp == '<' || cp == '>' || cp == '{' || cp == '}'
                    || cp == '|' || cp == '\\' || cp == '^' || cp == '`' || cp > 0x7e) {
                byte[] bytes = new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8);
                for (byte b : bytes) {
                    sb.append('%').append(String.format(Locale.ROOT, "%02X", b & 0xff));
                }
            } else {
                sb.appendCodePoint(cp);
            }
        }
        return sb.toString();
    }

    private static String normalizeResolved(URI resolved) {
        // java.net.URI keeps an empty path for `http://host`, browsers (and the WHATWG URL) use `/`.
        if ((resolved.getRawPath() == null || resolved.getRawPath().isEmpty()) && isHttpScheme(resolved)) {
            try {
                return new URI(resolved.getScheme(), resolved.getRawAuthority(), "/", resolved.getRawQuery(),
                        resolved.getRawFragment()).toString().replace("?#", "#");
            } catch (URISyntaxException e) {
                return resolved.toString();
            }
        }
        return resolved.toString();
    }
}
