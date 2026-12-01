package net.taptech.jcrawler.utils.sitemap;

import java.util.Objects;
import java.util.Optional;

/**
 * Where a sitemap comes from: a URL to fetch, or raw content.
 *
 * <p>Ported from {@code SitemapSource} in {@code packages/utils/src/internals/sitemap.ts}.
 */
public sealed interface SitemapSource permits SitemapSource.Remote, SitemapSource.Raw {

    record Remote(String url) implements SitemapSource {
        public Remote {
            Objects.requireNonNull(url, "url");
        }
    }

    record Raw(String content, Optional<String> contentType) implements SitemapSource {
        public Raw {
            Objects.requireNonNull(content, "content");
            contentType = contentType == null ? Optional.empty() : contentType;
        }

        public Raw(String content) {
            this(content, Optional.empty());
        }
    }

    static SitemapSource remote(String url) {
        return new Remote(url);
    }

    static SitemapSource raw(String content) {
        return new Raw(content);
    }
}
