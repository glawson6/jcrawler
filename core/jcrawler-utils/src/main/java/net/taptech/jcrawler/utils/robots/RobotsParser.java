package net.taptech.jcrawler.utils.robots;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import net.taptech.jcrawler.utils.url.Urls;

/**
 * Dependency-free robots.txt parser following RFC 9309 (plus the common {@code Crawl-delay} extension).
 *
 * <p>Replaces the {@code robots-parser} npm package used by {@code packages/utils/src/internals/robots.ts}.
 * Rules are grouped by {@code User-agent}; a request's user agent (its product token, i.e. the part before
 * {@code /}, case-insensitive) selects the most specific matching group, falling back to {@code *}. Within a
 * group the longest matching {@code Allow}/{@code Disallow} path wins, {@code Allow} winning ties. Paths support
 * {@code *} wildcards and a {@code $} end anchor; percent-encoding is normalised on both sides.
 */
public final class RobotsParser {

    private static final Pattern SEPARATOR = Pattern.compile(":", Pattern.LITERAL);

    private final Map<String, Group> groups;
    private final List<String> sitemaps;
    private final String host;

    private RobotsParser(Map<String, Group> groups, List<String> sitemaps, String host) {
        this.groups = groups;
        this.sitemaps = List.copyOf(sitemaps);
        this.host = host;
    }

    /** A rule: a path pattern and whether it allows or disallows. */
    record Rule(String pattern, boolean allow) {
        boolean matches(String path) {
            return matchesPattern(pattern, path);
        }
    }

    /** A user-agent group. */
    static final class Group {
        private final List<Rule> rules = new ArrayList<>();
        private Duration crawlDelay;
    }

    public static RobotsParser parse(String robotsUrl, String content) {
        Map<String, Group> groups = new LinkedHashMap<>();
        List<String> sitemaps = new ArrayList<>();
        List<Group> currentGroups = new ArrayList<>();
        boolean lastWasUserAgent = false;
        String text = content == null ? "" : content;

        for (String rawLine : text.split("\r\n|\r|\n")) {
            String line = rawLine;
            int hash = line.indexOf('#');
            if (hash >= 0) {
                line = line.substring(0, hash);
            }
            line = line.strip();
            if (line.isEmpty()) {
                continue;
            }
            String[] parts = SEPARATOR.split(line, 2);
            if (parts.length != 2) {
                continue;
            }
            String directive = parts[0].strip().toLowerCase(Locale.ROOT);
            String value = parts[1].strip();

            switch (directive) {
                case "user-agent": {
                    String agent = formatUserAgent(value);
                    if (!lastWasUserAgent) {
                        currentGroups = new ArrayList<>();
                    }
                    Group group = groups.computeIfAbsent(agent, key -> new Group());
                    if (!currentGroups.contains(group)) {
                        currentGroups.add(group);
                    }
                    lastWasUserAgent = true;
                    break;
                }
                case "allow":
                case "disallow": {
                    lastWasUserAgent = false;
                    if (currentGroups.isEmpty()) {
                        break;
                    }
                    if (value.isEmpty()) {
                        // `Disallow:` (empty) means allow everything; an empty Allow has no effect.
                        break;
                    }
                    Rule rule = new Rule(normalizePattern(value), "allow".equals(directive));
                    for (Group group : currentGroups) {
                        group.rules.add(rule);
                    }
                    break;
                }
                case "crawl-delay": {
                    lastWasUserAgent = false;
                    Duration delay = parseDelay(value);
                    if (delay != null) {
                        for (Group group : currentGroups) {
                            group.crawlDelay = delay;
                        }
                    }
                    break;
                }
                case "sitemap":
                    lastWasUserAgent = false;
                    if (!value.isEmpty()) {
                        sitemaps.add(value);
                    }
                    break;
                default:
                    lastWasUserAgent = false;
            }
        }
        String host = Urls.tryParse(robotsUrl).map(URI::getHost).map(h -> h.toLowerCase(Locale.ROOT)).orElse(null);
        return new RobotsParser(groups, sitemaps, host);
    }

    /**
     * Whether the URL may be crawled by the user agent. Empty when the URL is on another host than the robots
     * file (no statement can be made) or when no rule matches.
     */
    public Optional<Boolean> isAllowed(String url, String userAgent) {
        Optional<URI> parsed = Urls.tryParse(url);
        if (parsed.isEmpty()) {
            return Optional.empty();
        }
        URI uri = parsed.get();
        if (host != null && uri.getHost() != null && !host.equals(uri.getHost().toLowerCase(Locale.ROOT))) {
            return Optional.empty();
        }
        Group group = selectGroup(userAgent);
        if (group == null) {
            return Optional.empty();
        }
        String path = normalizePattern(pathAndQuery(uri));
        Rule best = null;
        for (Rule rule : group.rules) {
            if (!rule.matches(path)) {
                continue;
            }
            if (best == null || rule.pattern().length() > best.pattern().length()
                    || (rule.pattern().length() == best.pattern().length() && rule.allow() && !best.allow())) {
                best = rule;
            }
        }
        return best == null ? Optional.empty() : Optional.of(best.allow());
    }

    public Optional<Duration> getCrawlDelay(String userAgent) {
        Group group = selectGroup(userAgent);
        if (group != null && group.crawlDelay != null) {
            return Optional.of(group.crawlDelay);
        }
        Group wildcard = groups.get("*");
        return wildcard == null ? Optional.empty() : Optional.ofNullable(wildcard.crawlDelay);
    }

    public List<String> getSitemaps() {
        return sitemaps;
    }

    private Group selectGroup(String userAgent) {
        String agent = formatUserAgent(userAgent == null || userAgent.isBlank() ? "*" : userAgent);
        Group exact = groups.get(agent);
        if (exact != null) {
            return exact;
        }
        Group best = null;
        int bestLength = -1;
        for (Map.Entry<String, Group> entry : groups.entrySet()) {
            String key = entry.getKey();
            if ("*".equals(key)) {
                continue;
            }
            if (agent.startsWith(key) && key.length() > bestLength) {
                best = entry.getValue();
                bestLength = key.length();
            }
        }
        return best != null ? best : groups.get("*");
    }

    static String formatUserAgent(String userAgent) {
        String lower = userAgent.strip().toLowerCase(Locale.ROOT);
        int slash = lower.indexOf('/');
        return slash > -1 ? lower.substring(0, slash) : lower;
    }

    private static Duration parseDelay(String value) {
        try {
            double seconds = Double.parseDouble(value.trim());
            if (seconds < 0 || Double.isNaN(seconds) || Double.isInfinite(seconds)) {
                return null;
            }
            return Duration.ofMillis(Math.round(seconds * 1000));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String pathAndQuery(URI uri) {
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        String query = uri.getRawQuery();
        return query == null ? path : path + "?" + query;
    }

    /** Decodes unreserved percent-escapes and upper-cases the remaining ones so both sides compare equally. */
    static String normalizePattern(String pattern) {
        StringBuilder sb = new StringBuilder(pattern.length());
        int i = 0;
        while (i < pattern.length()) {
            char c = pattern.charAt(i);
            if (c == '%' && i + 2 < pattern.length()
                    && Character.digit(pattern.charAt(i + 1), 16) >= 0 && Character.digit(pattern.charAt(i + 2), 16) >= 0) {
                String hex = pattern.substring(i + 1, i + 3).toUpperCase(Locale.ROOT);
                String decoded = URLDecoder.decode("%" + hex, StandardCharsets.UTF_8);
                char d = decoded.charAt(0);
                if (decoded.length() == 1 && (Character.isLetterOrDigit(d) && d < 128 || "-._~".indexOf(d) >= 0)) {
                    sb.append(d);
                } else {
                    sb.append('%').append(hex);
                }
                i += 3;
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    static boolean matchesPattern(String pattern, String path) {
        boolean anchored = pattern.endsWith("$");
        String body = anchored ? pattern.substring(0, pattern.length() - 1) : pattern;
        String[] parts = body.split("\\*", -1);
        int position = 0;
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (i == 0) {
                if (!path.startsWith(part)) {
                    return false;
                }
                position = part.length();
            } else {
                int found = path.indexOf(part, position);
                if (found < 0) {
                    return false;
                }
                position = found + part.length();
            }
        }
        if (anchored) {
            // The last part must reach the end; a trailing `*` before `$` allows anything.
            return parts.length > 1 && parts[parts.length - 1].isEmpty() || position == path.length();
        }
        return true;
    }
}
