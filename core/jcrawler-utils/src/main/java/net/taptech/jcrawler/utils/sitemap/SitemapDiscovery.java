package net.taptech.jcrawler.utils.sitemap;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.taptech.jcrawler.utils.fetch.FetchOptions;
import net.taptech.jcrawler.utils.fetch.FetchResult;
import net.taptech.jcrawler.utils.fetch.JdkUrlFetcher;
import net.taptech.jcrawler.utils.fetch.UrlFetcher;
import net.taptech.jcrawler.utils.robots.RobotsTxtFetcher;
import net.taptech.jcrawler.utils.robots.RobotsTxtFile;
import net.taptech.jcrawler.utils.url.EnqueueStrategy;
import net.taptech.jcrawler.utils.url.Urls;

/**
 * Discovers sitemap files for a set of URLs: from robots.txt, from URLs that look like sitemaps, and from the
 * well-known paths {@code /sitemap.xml}, {@code /sitemap.txt} and {@code /sitemap_index.xml}.
 *
 * <p>Ported from {@code discoverValidSitemaps} in {@code packages/utils/src/internals/sitemap.ts}.
 */
public final class SitemapDiscovery {

    private static final Logger log = LoggerFactory.getLogger(SitemapDiscovery.class);
    private static final Pattern SITEMAP_URL = Pattern.compile("sitemap(?:_index)?\\.(?:xml|txt)(?:\\.gz)?$", Pattern.CASE_INSENSITIVE);
    private static final List<String> CANDIDATE_PATHS = List.of("/sitemap.xml", "/sitemap.txt", "/sitemap_index.xml");

    /** Options of {@link #discoverValidSitemaps}. */
    public record DiscoveryOptions(UrlFetcher fetcher, Optional<String> proxyUrl, Duration timeout, Duration requestTimeout) {
        public DiscoveryOptions {
            fetcher = fetcher == null ? new JdkUrlFetcher() : fetcher;
            proxyUrl = proxyUrl == null ? Optional.empty() : proxyUrl;
            timeout = timeout == null ? Duration.ofSeconds(60) : timeout;
            requestTimeout = requestTimeout == null ? Duration.ofSeconds(20) : requestTimeout;
        }

        public static DiscoveryOptions defaults() {
            return new DiscoveryOptions(null, null, null, null);
        }

        public static DiscoveryOptions of(UrlFetcher fetcher) {
            return new DiscoveryOptions(fetcher, null, null, null);
        }
    }

    private SitemapDiscovery() {
    }

    public static List<String> discoverValidSitemaps(List<String> urls, DiscoveryOptions options) {
        DiscoveryOptions effective = options == null ? DiscoveryOptions.defaults() : options;
        Instant deadline = Instant.now().plus(effective.timeout());
        Map<String, List<String>> byHost = new LinkedHashMap<>();
        for (String url : urls) {
            String host = Urls.tryParse(url).map(URI::getHost).orElse("");
            byHost.computeIfAbsent(host, h -> new ArrayList<>()).add(url);
        }
        Set<String> discovered = new LinkedHashSet<>();
        for (Map.Entry<String, List<String>> entry : byHost.entrySet()) {
            if (entry.getKey().isEmpty()) {
                continue;
            }
            if (Instant.now().isAfter(deadline)) {
                log.warn("Sitemap discovery timed out after {}", effective.timeout());
                break;
            }
            discoverForHost(entry.getKey(), entry.getValue(), effective, deadline, discovered);
        }
        return new ArrayList<>(discovered);
    }

    private static void discoverForHost(String hostname, List<String> hostUrls, DiscoveryOptions options,
                                        Instant deadline, Set<String> discovered) {
        FetchOptions fetchOptions = FetchOptions.get(options.requestTimeout());
        if (options.proxyUrl().isPresent()) {
            fetchOptions = fetchOptions.withProxyUrl(options.proxyUrl().get());
        }
        try {
            RobotsTxtFile robots = RobotsTxtFetcher.find(hostUrls.get(0), options.fetcher(), fetchOptions);
            // Surface all referenced sitemaps, including cross-host; scoping happens at load time.
            discovered.addAll(robots.getSitemaps(EnqueueStrategy.ALL));
        } catch (IOException | RuntimeException e) {
            log.warn("Failed to fetch robots.txt file for {}", hostname, e);
        }

        Optional<String> sitemapLike = hostUrls.stream().filter(url -> SITEMAP_URL.matcher(url).find()).findFirst();
        if (sitemapLike.isPresent()) {
            discovered.add(sitemapLike.get());
            return;
        }
        try {
            URI first = new URI(hostUrls.get(0).trim());
            for (String path : CANDIDATE_PATHS) {
                if (Instant.now().isAfter(deadline)) {
                    return;
                }
                // The guessed candidates are well-known paths on the same origin: no query string or fragment.
                String candidate = new URI(first.getScheme(), first.getRawAuthority(), path, null, null).toString();
                if (urlExists(candidate, options.fetcher(), fetchOptions.withMethod("HEAD"))) {
                    discovered.add(candidate);
                }
            }
        } catch (URISyntaxException e) {
            log.debug("Cannot build sitemap candidates for {}", hostname, e);
        }
    }

    private static boolean urlExists(String url, UrlFetcher fetcher, FetchOptions options) {
        try (FetchResult response = fetcher.fetch(url, options)) {
            return response.status() >= 200 && response.status() < 400;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    static boolean looksLikeSitemap(String url) {
        return SITEMAP_URL.matcher(Objects.requireNonNullElse(url, "")).find();
    }
}
