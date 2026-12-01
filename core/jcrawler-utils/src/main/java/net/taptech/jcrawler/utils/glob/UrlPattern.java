package net.taptech.jcrawler.utils.glob;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A URL pattern: either a minimatch-style glob or a regular expression.
 *
 * <p>Ported from {@code UrlPatternInput} / {@code UrlPatternObject} in
 * {@code packages/basic-crawler/src/internals/enqueue-links/shared.ts}.
 */
public sealed interface UrlPattern permits UrlPattern.Glob, UrlPattern.Regex {

    boolean matches(String url);

    static UrlPattern glob(String glob) {
        return new Glob(glob);
    }

    static UrlPattern regex(String regex) {
        return new Regex(Pattern.compile(regex));
    }

    static UrlPattern regex(Pattern pattern) {
        return new Regex(pattern);
    }

    /** A glob pattern such as {@code https://crawlee.dev/**}. */
    record Glob(String glob, Pattern compiled) implements UrlPattern {

        public Glob {
            Objects.requireNonNull(glob, "glob");
            if (compiled == null) {
                compiled = UrlGlob.compile(glob);
            }
        }

        public Glob(String glob) {
            this(glob, null);
        }

        @Override
        public boolean matches(String url) {
            return url != null && compiled.matcher(url).matches();
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Glob other && glob.equals(other.glob);
        }

        @Override
        public int hashCode() {
            return glob.hashCode();
        }
    }

    /** A regular expression tested with {@code find()} semantics, like JavaScript's {@code RegExp#test}. */
    record Regex(Pattern pattern) implements UrlPattern {

        public Regex {
            Objects.requireNonNull(pattern, "pattern");
        }

        @Override
        public boolean matches(String url) {
            return url != null && pattern.matcher(url).find();
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Regex other && pattern.pattern().equals(other.pattern.pattern())
                    && pattern.flags() == other.pattern.flags();
        }

        @Override
        public int hashCode() {
            return pattern.pattern().hashCode() * 31 + pattern.flags();
        }
    }
}
