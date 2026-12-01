package net.taptech.jcrawler.utils.robots;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.taptech.jcrawler.utils.url.EnqueueStrategy;
import net.taptech.jcrawler.utils.url.Urls;

/**
 * Loads and queries information from a robots.txt file.
 *
 * <p>Ported from {@code packages/utils/src/internals/robots.ts} ({@code RobotsTxtFile}). Fetching lives in
 * {@link RobotsTxtFetcher} so this class stays free of HTTP concerns.
 */
public final class RobotsTxtFile {

    private static final Logger log = LoggerFactory.getLogger(RobotsTxtFile.class);

    private final String url;
    private final RobotsParser parser;
    private final Boolean fixedAnswer;

    private RobotsTxtFile(String url, RobotsParser parser, Boolean fixedAnswer) {
        this.url = url;
        this.parser = parser;
        this.fixedAnswer = fixedAnswer;
    }

    /** Builds a file from explicit content instead of loading it from the target site. */
    public static RobotsTxtFile from(String url, String content) {
        return new RobotsTxtFile(url, RobotsParser.parse(url, content), null);
    }

    /** A file that allows everything (an unavailable 4xx robots.txt per RFC 9309). */
    public static RobotsTxtFile allowAll(String url) {
        return new RobotsTxtFile(url, RobotsParser.parse(url, ""), Boolean.TRUE);
    }

    /** A file that disallows everything (an unreachable 5xx robots.txt per RFC 9309). */
    public static RobotsTxtFile disallowAll(String url) {
        return new RobotsTxtFile(url, RobotsParser.parse(url, ""), Boolean.FALSE);
    }

    /** The URL of the robots.txt file. */
    public String url() {
        return url;
    }

    public boolean isAllowed(String target) {
        return isAllowed(target, "*");
    }

    /** Whether the URL should be crawled. No explicit rule for the URL means it is allowed. */
    public boolean isAllowed(String target, String userAgent) {
        if (fixedAnswer != null) {
            return fixedAnswer;
        }
        return parser.isAllowed(target, userAgent).orElse(Boolean.TRUE);
    }

    public Optional<Duration> getCrawlDelay() {
        return getCrawlDelay("*");
    }

    public Optional<Duration> getCrawlDelay(String userAgent) {
        if (fixedAnswer != null) {
            return Optional.empty();
        }
        return parser.getCrawlDelay(userAgent);
    }

    /** The raw sitemap URLs listed in the file. */
    public List<String> sitemapUrls() {
        return fixedAnswer != null ? List.of() : parser.getSitemaps();
    }

    public List<String> getSitemaps() {
        return getSitemaps(EnqueueStrategy.SAME_HOSTNAME);
    }

    /**
     * Sitemap URLs referenced in the file, filtered by {@code strategy} relative to the robots.txt host. Non
     * http(s) schemes are always dropped. A {@code null} strategy returns all http(s) sitemaps.
     */
    public List<String> getSitemaps(EnqueueStrategy strategy) {
        List<String> result = new ArrayList<>();
        for (String sitemapUrl : sitemapUrls()) {
            Urls.FilterResult filter = Urls.filterUrl(sitemapUrl, url, strategy == null ? EnqueueStrategy.ALL : strategy);
            if (!filter.allowed()) {
                log.warn("Skipping sitemap {} listed in robots.txt at {}: {}.", sitemapUrl, url, filter.reason().orElse(""));
                continue;
            }
            result.add(sitemapUrl);
        }
        return result;
    }
}
