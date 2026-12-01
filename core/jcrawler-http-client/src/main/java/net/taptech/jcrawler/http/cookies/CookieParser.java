package net.taptech.jcrawler.http.cookies;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * RFC 6265 section 5.2 {@code Set-Cookie} parser. The returned cookie has {@code hostOnly=true} and
 * {@code pathIsDefault=true} placeholders when the respective attributes are absent; the jar fixes them
 * up against the request URL in {@link InMemoryCookieJar#setCookie(Cookie, URI)}.
 */
public final class CookieParser {

    private record DateFormat(DateTimeFormatter formatter, boolean zoned) {
    }

    private static final List<DateFormat> DATE_FORMATS = List.of(
            new DateFormat(DateTimeFormatter.RFC_1123_DATE_TIME, true),
            new DateFormat(new DateTimeFormatterBuilder().parseCaseInsensitive()
                    .appendPattern("EEEE, dd-MMM-").appendValueReduced(ChronoField.YEAR, 2, 2, 1970)
                    .appendPattern(" HH:mm:ss zzz").toFormatter(Locale.US), true),
            new DateFormat(new DateTimeFormatterBuilder().parseCaseInsensitive()
                    .appendPattern("EEE, dd-MMM-").appendValueReduced(ChronoField.YEAR, 2, 2, 1970)
                    .appendPattern(" HH:mm:ss zzz").toFormatter(Locale.US), true),
            new DateFormat(DateTimeFormatter.ofPattern("EEE, dd-MMM-yyyy HH:mm:ss zzz", Locale.US), true),
            new DateFormat(DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm:ss zzz", Locale.US), true),
            new DateFormat(DateTimeFormatter.ofPattern("EEE MMM d HH:mm:ss yyyy", Locale.US), false),
            new DateFormat(DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss", Locale.US), false));

    private CookieParser() {
    }

    public static Optional<Cookie> parseSetCookie(String header) {
        if (header == null) {
            return Optional.empty();
        }
        String[] parts = header.split(";");
        String nameValue = parts[0].trim();
        int eq = nameValue.indexOf('=');
        String key;
        String value;
        if (eq < 0) {
            // tough-cookie loose mode is off: a cookie without '=' is invalid
            return Optional.empty();
        }
        key = nameValue.substring(0, eq).trim();
        value = nameValue.substring(eq + 1).trim();
        if (key.isEmpty() || key.indexOf(' ') >= 0 || key.indexOf('\t') >= 0) {
            return Optional.empty();
        }
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            value = value.substring(1, value.length() - 1);
        }
        Instant now = Instant.now();
        Cookie.Builder b = Cookie.builder(key, value).creation(now).lastAccessed(now).hostOnly(true).pathIsDefault(true).path("/");
        for (int i = 1; i < parts.length; i++) {
            String attr = parts[i].trim();
            if (attr.isEmpty()) {
                continue;
            }
            int aeq = attr.indexOf('=');
            String aname = (aeq < 0 ? attr : attr.substring(0, aeq)).trim().toLowerCase(Locale.ROOT);
            String avalue = aeq < 0 ? "" : attr.substring(aeq + 1).trim();
            switch (aname) {
                case "expires" -> parseDate(avalue).ifPresent(b::expires);
                case "max-age" -> {
                    if (avalue.matches("-?\\d+")) {
                        b.maxAge(Long.parseLong(avalue));
                    }
                }
                case "domain" -> {
                    String d = avalue;
                    if (d.startsWith(".")) {
                        d = d.substring(1);
                    }
                    if (d.endsWith(".")) {
                        d = d.substring(0, d.length() - 1);
                    }
                    if (!d.isEmpty()) {
                        b.domain(d.toLowerCase(Locale.ROOT)).hostOnly(false);
                    }
                }
                case "path" -> {
                    if (avalue.startsWith("/")) {
                        b.path(avalue).pathIsDefault(false);
                    }
                }
                case "secure" -> b.secure(true);
                case "httponly" -> b.httpOnly(true);
                case "samesite" -> {
                    String s = avalue.toLowerCase(Locale.ROOT);
                    if (s.equals("lax") || s.equals("strict") || s.equals("none")) {
                        b.sameSite(s);
                    }
                }
                default -> {
                    // extensions are ignored
                }
            }
        }
        return Optional.of(b.build());
    }

    /** Parses a cookie-date (RFC 1123 and the usual legacy variants); zone-less dates are taken as GMT. */
    public static Optional<Instant> parseDate(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        String t = text.trim().replaceAll("\\s+", " ");
        for (DateFormat f : DATE_FORMATS) {
            try {
                if (f.zoned()) {
                    return Optional.of(Instant.from(f.formatter().parse(t)));
                }
                return Optional.of(LocalDateTime.parse(t, f.formatter()).toInstant(ZoneOffset.UTC));
            } catch (java.time.DateTimeException ignored) {
                // try next
            }
        }
        return Optional.empty();
    }

    /** Parses one {@code name=value} fragment of a {@code Cookie} request header. */
    public static Optional<Cookie> parseCookiePair(String fragment) {
        return parseSetCookie(fragment);
    }
}
