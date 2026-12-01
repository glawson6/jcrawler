package net.taptech.jcrawler.utils.robots;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.Optional;

import net.taptech.jcrawler.utils.fetch.FetchOptions;
import net.taptech.jcrawler.utils.fetch.FetchResult;
import net.taptech.jcrawler.utils.fetch.UrlFetcher;

/**
 * Locates and fetches the robots.txt for a URL using a {@link UrlFetcher}.
 *
 * <p>Ported from {@code RobotsTxtFile.find} / {@code #load} in {@code packages/utils/src/internals/robots.ts}.
 * RFC 9309: an unavailable (4xx) robots.txt allows everything, an unreachable (5xx) one disallows everything;
 * any other non-2xx status is an error.
 */
public final class RobotsTxtFetcher {

    private RobotsTxtFetcher() {
    }

    /** The robots.txt URL for any URL of a site: {@code /robots.txt} on the same origin. */
    public static String robotsUrlFor(String url) {
        try {
            URI uri = new URI(url.trim());
            return new URI(uri.getScheme(), uri.getRawAuthority(), "/robots.txt", null, null).toString();
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Invalid URL: " + url, e);
        }
    }

    public static RobotsTxtFile find(String url, UrlFetcher fetcher, Duration timeout) throws IOException {
        return find(url, fetcher, FetchOptions.get(timeout));
    }

    public static RobotsTxtFile find(String url, UrlFetcher fetcher, FetchOptions options) throws IOException {
        String robotsUrl = robotsUrlFor(url);
        FetchOptions effective = (options == null ? FetchOptions.defaults() : options).withMethod("GET");
        try (FetchResult response = fetcher.fetch(robotsUrl, effective)) {
            int status = response.status();
            if (status >= 400 && status < 600) {
                return status < 500 ? RobotsTxtFile.allowAll(robotsUrl) : RobotsTxtFile.disallowAll(robotsUrl);
            }
            if (status < 200 || status >= 300) {
                throw new IOException("Failed to load robots.txt from " + robotsUrl + ": HTTP " + status);
            }
            return RobotsTxtFile.from(robotsUrl, response.text());
        }
    }

    /** Like {@link #find} but never throws: fetch failures yield an allow-all file. */
    public static Optional<RobotsTxtFile> tryFind(String url, UrlFetcher fetcher, FetchOptions options) {
        try {
            return Optional.of(find(url, fetcher, options));
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }
}
