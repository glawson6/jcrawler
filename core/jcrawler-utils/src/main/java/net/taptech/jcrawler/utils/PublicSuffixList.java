package net.taptech.jcrawler.utils;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.IDN;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Mozilla Public Suffix List lookup, the dependency-free replacement for {@code tldts.getDomain}.
 *
 * <p>Ported from the {@code tldts} usage in {@code packages/utils/src/internals/url.ts}. Supports the ICANN and
 * private sections, wildcard rules ({@code *.ck}) and exception rules ({@code !www.ck}).
 */
public final class PublicSuffixList {

    private static final String RESOURCE = "/net/taptech/jcrawler/utils/public_suffix_list.dat";

    private static final class Holder {
        private static final PublicSuffixList BUNDLED = load();
    }

    private final Set<String> rules;
    private final Set<String> wildcards;
    private final Set<String> exceptions;

    private PublicSuffixList(Set<String> rules, Set<String> wildcards, Set<String> exceptions) {
        this.rules = rules;
        this.wildcards = wildcards;
        this.exceptions = exceptions;
    }

    /** The list bundled with jcrawler, loaded lazily once. */
    public static PublicSuffixList bundled() {
        return Holder.BUNDLED;
    }

    /** Parses a list in the public suffix list file format. */
    public static PublicSuffixList parse(BufferedReader reader) throws IOException {
        Set<String> rules = new HashSet<>();
        Set<String> wildcards = new HashSet<>();
        Set<String> exceptions = new HashSet<>();
        String line;
        while ((line = reader.readLine()) != null) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("//")) {
                continue;
            }
            int space = trimmed.indexOf(' ');
            if (space > 0) {
                trimmed = trimmed.substring(0, space);
            }
            String rule = toAscii(trimmed.toLowerCase(Locale.ROOT));
            if (rule.startsWith("!")) {
                exceptions.add(rule.substring(1));
            } else if (rule.startsWith("*.")) {
                wildcards.add(rule.substring(2));
            } else {
                rules.add(rule);
            }
        }
        return new PublicSuffixList(rules, wildcards, exceptions);
    }

    /** IDNA conversion that keeps the input when the JDK's IDNA2003 tables reject a code point. */
    private static String toAscii(String label) {
        try {
            return IDN.toASCII(label);
        } catch (IllegalArgumentException e) {
            return label;
        }
    }

    private static PublicSuffixList load() {
        try (InputStream in = PublicSuffixList.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Missing resource " + RESOURCE);
            }
            return parse(new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The public suffix of {@code host}, e.g. {@code co.uk} for {@code www.example.co.uk}. Empty when the
     * host is an IP address, empty, or has no label structure. A host whose TLD is unknown still gets its
     * last label as suffix (the "*" default rule), matching {@code tldts} without strict mode.
     */
    public Optional<String> publicSuffix(String host) {
        String normalized = normalize(host);
        if (normalized == null) {
            return Optional.empty();
        }
        String[] labels = normalized.split("\\.");
        int suffixLabels = matchSuffixLabels(labels);
        if (suffixLabels <= 0) {
            return Optional.empty();
        }
        return Optional.of(String.join(".", java.util.Arrays.asList(labels).subList(labels.length - suffixLabels, labels.length)));
    }

    /**
     * The registrable domain (public suffix plus one label), e.g. {@code example.co.uk}. Empty for IP addresses,
     * {@code localhost}-style single labels, or hosts that are themselves a public suffix.
     */
    public Optional<String> registrableDomain(String host) {
        String normalized = normalize(host);
        if (normalized == null) {
            return Optional.empty();
        }
        String[] labels = normalized.split("\\.");
        int suffixLabels = matchSuffixLabels(labels);
        if (suffixLabels <= 0 || labels.length <= suffixLabels) {
            return Optional.empty();
        }
        return Optional.of(String.join(".", java.util.Arrays.asList(labels).subList(labels.length - suffixLabels - 1, labels.length)));
    }

    private int matchSuffixLabels(String[] labels) {
        int best = 0;
        for (int i = labels.length - 1; i >= 0; i--) {
            String candidate = join(labels, i);
            if (exceptions.contains(candidate)) {
                // Exception rule: the suffix is the candidate minus its first label.
                return labels.length - i - 1;
            }
            if (rules.contains(candidate)) {
                best = Math.max(best, labels.length - i);
            }
            if (i > 0 && wildcards.contains(candidate)) {
                best = Math.max(best, labels.length - i + 1);
            }
        }
        if (best == 0) {
            // Default rule "*": the TLD itself is a public suffix.
            best = 1;
        }
        return best;
    }

    private static String join(String[] labels, int from) {
        return String.join(".", java.util.Arrays.asList(labels).subList(from, labels.length));
    }

    private static String normalize(String host) {
        if (host == null) {
            return null;
        }
        String h = host.trim().toLowerCase(Locale.ROOT);
        if (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        if (h.isEmpty() || h.startsWith("[") || isIpv4(h) || h.indexOf(':') >= 0) {
            return null;
        }
        if (!h.contains(".")) {
            return null;
        }
        return toAscii(h);
    }

    private static boolean isIpv4(String host) {
        String[] parts = host.split("\\.");
        if (parts.length != 4) {
            return false;
        }
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3) {
                return false;
            }
            for (int i = 0; i < part.length(); i++) {
                if (!Character.isDigit(part.charAt(i))) {
                    return false;
                }
            }
            if (Integer.parseInt(part) > 255) {
                return false;
            }
        }
        return true;
    }
}
