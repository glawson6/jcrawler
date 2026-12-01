package net.taptech.jcrawler.utils.sitemap;

import java.util.Objects;
import java.util.Optional;

/**
 * A {@code <url>} entry of a sitemap.
 *
 * <p>Ported from {@code SitemapUrl} in {@code packages/utils/src/internals/sitemap.ts}. {@code originSitemapUrl} is
 * the URL of the sitemap the entry came from, or {@code raw://<sha256>} for raw string sources.
 */
public record SitemapEntry(String loc, Optional<String> lastmod, Optional<String> changefreq, Optional<Double> priority,
                           String originSitemapUrl) {

    public SitemapEntry {
        Objects.requireNonNull(loc, "loc");
        lastmod = lastmod == null ? Optional.empty() : lastmod;
        changefreq = changefreq == null ? Optional.empty() : changefreq;
        priority = priority == null ? Optional.empty() : priority;
    }

    public SitemapEntry withOrigin(String origin) {
        return new SitemapEntry(loc, lastmod, changefreq, priority, origin);
    }
}
