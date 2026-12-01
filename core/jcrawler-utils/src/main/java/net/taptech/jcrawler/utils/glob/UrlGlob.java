package net.taptech.jcrawler.utils.glob;

import java.util.regex.Pattern;

/**
 * Compiles minimatch-style URL globs to regular expressions.
 *
 * <p>Ported from the {@code minimatch} usage in {@code packages/basic-crawler/src/internals/enqueue-links/shared.ts}
 * ({@code new Minimatch(glob, { nocase: true })}). Supported: {@code *} (anything but {@code /}), {@code **}
 * (anything), {@code ?} (one character but {@code /}), {@code {a,b}} alternation, {@code [...]}/{@code [!...]}
 * classes and {@code \} escapes. The match is case-insensitive and must cover the whole URL.
 */
public final class UrlGlob {

    private UrlGlob() {
    }

    public static Pattern compile(String glob) {
        if (glob == null || glob.trim().isEmpty()) {
            throw new IllegalArgumentException("Cannot parse Glob pattern '" + glob + "': it must be an non-empty string");
        }
        String trimmed = glob.trim();
        StringBuilder regex = new StringBuilder("^");
        int braceDepth = 0;
        int i = 0;
        while (i < trimmed.length()) {
            char c = trimmed.charAt(i);
            switch (c) {
                case '\\':
                    if (i + 1 < trimmed.length()) {
                        regex.append(Pattern.quote(String.valueOf(trimmed.charAt(i + 1))));
                        i += 2;
                    } else {
                        regex.append("\\\\");
                        i++;
                    }
                    break;
                case '*':
                    if (i + 1 < trimmed.length() && trimmed.charAt(i + 1) == '*') {
                        regex.append(".*");
                        i += 2;
                        // Collapse any further stars.
                        while (i < trimmed.length() && trimmed.charAt(i) == '*') {
                            i++;
                        }
                    } else {
                        regex.append("[^/]*");
                        i++;
                    }
                    break;
                case '?':
                    regex.append("[^/]");
                    i++;
                    break;
                case '{':
                    braceDepth++;
                    regex.append("(?:");
                    i++;
                    break;
                case '}':
                    if (braceDepth > 0) {
                        braceDepth--;
                        regex.append(')');
                    } else {
                        regex.append("\\}");
                    }
                    i++;
                    break;
                case ',':
                    if (braceDepth > 0) {
                        regex.append('|');
                    } else {
                        regex.append(',');
                    }
                    i++;
                    break;
                case '[': {
                    int close = trimmed.indexOf(']', i + 1);
                    if (close < 0) {
                        regex.append("\\[");
                        i++;
                        break;
                    }
                    String body = trimmed.substring(i + 1, close);
                    boolean negate = body.startsWith("!") || body.startsWith("^");
                    if (negate) {
                        body = body.substring(1);
                    }
                    regex.append('[');
                    if (negate) {
                        regex.append('^');
                    }
                    for (int k = 0; k < body.length(); k++) {
                        char b = body.charAt(k);
                        if (b == '\\' || b == '[' || b == ']' || b == '&' || b == '^') {
                            regex.append('\\');
                        }
                        regex.append(b);
                    }
                    regex.append(']');
                    i = close + 1;
                    break;
                }
                default:
                    if ("().+|^$".indexOf(c) >= 0) {
                        regex.append('\\');
                    }
                    regex.append(c);
                    i++;
            }
        }
        regex.append('$');
        return Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL);
    }

    public static boolean matches(String glob, String url) {
        return compile(glob).matcher(url).matches();
    }
}
