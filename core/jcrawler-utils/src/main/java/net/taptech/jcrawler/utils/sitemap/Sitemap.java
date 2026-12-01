package net.taptech.jcrawler.utils.sitemap;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Loads one or more sitemaps, following references in sitemap index files, and exposes the contained URLs.
 *
 * <p>Ported from {@code Sitemap} in {@code packages/utils/src/internals/sitemap.ts}.
 */
public final class Sitemap {

    private static final Logger log = LoggerFactory.getLogger(Sitemap.class);

    private final List<String> urls;

    public Sitemap(List<String> urls) {
        this.urls = List.copyOf(urls);
    }

    public List<String> urls() {
        return urls;
    }

    /** Fetches sitemap content from the given URLs and returns the URLs of the referenced pages. */
    public static Sitemap load(List<String> sitemapUrls, ParseOptions options) {
        List<SitemapSource> sources = new ArrayList<>();
        for (String url : sitemapUrls) {
            sources.add(new SitemapSource.Remote(url));
        }
        return parse(sources, options);
    }

    public static Sitemap load(String sitemapUrl, ParseOptions options) {
        return load(List.of(sitemapUrl), options);
    }

    /** Parses XML sitemap content from a string. Referenced sitemaps are loaded via HTTP. */
    public static Sitemap fromXmlString(String content, ParseOptions options) {
        return parse(List.of(new SitemapSource.Raw(content)), options);
    }

    public static Sitemap fromXmlString(String content) {
        return fromXmlString(content, ParseOptions.defaults());
    }

    /**
     * Tries the most common sitemap locations, {@code /sitemap.xml} and {@code /sitemap.txt}. Network errors
     * are not reported.
     */
    public static Sitemap tryCommonNames(String siteUrl, ParseOptions options) {
        ParseOptions effective = (options == null ? ParseOptions.defaults() : options).toBuilder()
                .reportNetworkErrors(false)
                .build();
        try {
            URI base = new URI(siteUrl.trim());
            List<String> candidates = List.of(
                    new URI(base.getScheme(), base.getRawAuthority(), "/sitemap.xml", null, null).toString(),
                    new URI(base.getScheme(), base.getRawAuthority(), "/sitemap.txt", null, null).toString());
            return load(candidates, effective);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Invalid URL: " + siteUrl, e);
        }
    }

    private static Sitemap parse(List<SitemapSource> sources, ParseOptions options) {
        List<String> urls = new ArrayList<>();
        try {
            for (SitemapEntry entry : SitemapParser.parseAll(sources, options)) {
                urls.add(entry.loc());
            }
        } catch (RuntimeException e) {
            log.warn("Sitemap.load: Failed to load sitemap, returning empty result. ({})", e.toString());
            return new Sitemap(List.of());
        }
        return new Sitemap(urls);
    }
}
