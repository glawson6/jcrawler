package net.taptech.jcrawler.request;

import java.net.IDN;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Port of {@code normalizeUrl} from {@code @apify/utilities}: trim; lower-case scheme and host (default
 * port dropped, credentials dropped); drop query parameters whose name starts with {@code utm_}
 * (case-sensitive); stable-sort parameters by name and re-serialize them in
 * {@code application/x-www-form-urlencoded} form; strip exactly one trailing slash from the path; keep the
 * fragment only when asked. Returns empty for unparseable input.
 */
public final class UrlNormalizer {

    private static final Pattern URL = Pattern.compile(
            "^([a-zA-Z][a-zA-Z0-9+.-]*):(//)?([^/?#]*)([^?#]*)(\\?[^#]*)?(#.*)?$", Pattern.DOTALL);

    private UrlNormalizer() {
    }

    public static Optional<String> normalize(String url, boolean keepFragment) {
        if (url == null) {
            return Optional.empty();
        }
        String trimmed = url.trim();
        if (trimmed.isEmpty()) {
            return Optional.empty();
        }
        Matcher m = URL.matcher(trimmed);
        if (!m.matches() || m.group(2) == null) {
            return Optional.empty();
        }
        String scheme = m.group(1).toLowerCase(Locale.ROOT);
        String authority = m.group(3);
        String path = m.group(4) == null ? "" : m.group(4);
        String query = m.group(5) == null ? "" : m.group(5).substring(1);
        String fragment = m.group(6) == null ? "" : m.group(6);

        int at = authority.lastIndexOf('@');
        if (at >= 0) {
            authority = authority.substring(at + 1);
        }
        if (authority.isEmpty() && !scheme.equals("file")) {
            return Optional.empty();
        }
        String host = authority;
        String port = "";
        int colon = authority.lastIndexOf(':');
        if (colon >= 0 && !authority.endsWith("]")) {
            host = authority.substring(0, colon);
            port = authority.substring(colon + 1);
        }
        host = host.toLowerCase(Locale.ROOT);
        try {
            host = IDN.toASCII(host, IDN.ALLOW_UNASSIGNED).toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException ignored) {
            // keep as-is
        }
        if (isDefaultPort(scheme, port)) {
            port = "";
        }
        if (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        String search = normalizeQuery(query);
        StringBuilder sb = new StringBuilder();
        sb.append(scheme).append("://").append(host);
        if (!port.isEmpty()) {
            sb.append(':').append(port);
        }
        sb.append(path);
        if (!search.isEmpty()) {
            sb.append('?').append(search);
        }
        if (keepFragment && fragment.length() > 1) {
            sb.append(fragment);
        }
        return Optional.of(sb.toString());
    }

    private static boolean isDefaultPort(String scheme, String port) {
        if (port.isEmpty()) {
            return true;
        }
        return switch (scheme) {
            case "http", "ws" -> port.equals("80");
            case "https", "wss" -> port.equals("443");
            case "ftp" -> port.equals("21");
            default -> false;
        };
    }

    private static String normalizeQuery(String query) {
        if (query.isEmpty()) {
            return "";
        }
        List<String[]> pairs = new ArrayList<>();
        for (String part : query.split("&")) {
            if (part.isEmpty()) {
                continue;
            }
            int eq = part.indexOf('=');
            String rawKey = eq < 0 ? part : part.substring(0, eq);
            String rawValue = eq < 0 ? "" : part.substring(eq + 1);
            String key = decode(rawKey);
            if (key.startsWith("utm_")) {
                continue;
            }
            pairs.add(new String[] {key, decode(rawValue)});
        }
        pairs.sort((a, b) -> a[0].compareTo(b[0])); // stable, UTF-16 code unit order like URLSearchParams.sort()
        StringBuilder sb = new StringBuilder();
        for (String[] p : pairs) {
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(encode(p[0])).append('=').append(encode(p[1]));
        }
        return sb.toString();
    }

    private static String decode(String s) {
        try {
            return URLDecoder.decode(s, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return s;
        }
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
