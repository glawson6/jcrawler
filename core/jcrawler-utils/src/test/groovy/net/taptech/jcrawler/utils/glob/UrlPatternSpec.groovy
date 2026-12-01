package net.taptech.jcrawler.utils.glob

import java.util.regex.Pattern
import spock.lang.Specification

class UrlPatternSpec extends Specification {

    def "glob and regex patterns match URLs"() {
        expect:
        UrlPattern.glob("https://example.com/**").matches("https://example.com/a/b")
        !UrlPattern.glob("https://example.com/**").matches("https://other.com/")
        UrlPattern.regex("example\\.com/a").matches("https://example.com/a/b")
        UrlPattern.regex(Pattern.compile("^https://")).matches("https://x.com")
        !UrlPattern.regex("^ftp://").matches("https://x.com")
        !UrlPattern.glob("x").matches(null)
    }

    def "patterns are value objects usable as cache keys"() {
        expect:
        UrlPattern.glob("a/**") == UrlPattern.glob("a/**")
        UrlPattern.glob("a/**").hashCode() == UrlPattern.glob("a/**").hashCode()
        UrlPattern.regex("a") == UrlPattern.regex("a")
        UrlPattern.glob("a") != UrlPattern.regex("a")
    }

    def "sealed hierarchy exposes the two shapes"() {
        expect:
        UrlPattern.glob("a") instanceof UrlPattern.Glob
        UrlPattern.regex("a") instanceof UrlPattern.Regex
        ((UrlPattern.Glob) UrlPattern.glob("a/**")).glob() == "a/**"
    }
}
