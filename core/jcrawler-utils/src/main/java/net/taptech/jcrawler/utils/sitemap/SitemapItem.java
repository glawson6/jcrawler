package net.taptech.jcrawler.utils.sitemap;

/**
 * An item yielded by {@link SitemapParser}: either a page URL or a reference to a nested sitemap.
 *
 * <p>Ported from {@code SitemapUrl | NestedSitemap} in {@code packages/utils/src/internals/sitemap.ts}.
 */
public sealed interface SitemapItem permits SitemapItem.Url, SitemapItem.NestedSitemap {

    /** The URL of the item (page URL or nested sitemap URL). */
    String loc();

    record Url(SitemapEntry entry) implements SitemapItem {
        @Override
        public String loc() {
            return entry.loc();
        }
    }

    record NestedSitemap(String loc) implements SitemapItem {
    }
}
