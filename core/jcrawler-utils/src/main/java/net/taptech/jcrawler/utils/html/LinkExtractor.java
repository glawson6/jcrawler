package net.taptech.jcrawler.utils.html;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import net.taptech.jcrawler.utils.url.Urls;

/**
 * Extracts link URLs from a parsed document.
 *
 * <p>Ported from {@code packages/utils/src/internals/cheerio.ts} ({@code extractUrlsFromCheerio}).
 */
public final class LinkExtractor {

    private LinkExtractor() {
    }

    /**
     * @param doc the document to extract URLs from
     * @param selector a CSS selector for matching link elements (default {@code a})
     * @param baseUrl a URL for resolving relative links (may be null or empty)
     * @throws IllegalArgumentException when a relative URL is encountered with no base URL
     * @return absolute URLs in document order, duplicates removed
     */
    public static List<String> extractUrls(Document doc, String selector, String baseUrl) {
        String effectiveSelector = selector == null || selector.isBlank() ? "a" : selector;
        String effectiveBase = baseUrl == null ? "" : baseUrl;

        Element baseElement = doc.selectFirst("base[href]");
        if (baseElement != null) {
            String base = baseElement.attr("href");
            Optional<String> absoluteBase = Urls.tryAbsoluteUrl(base, effectiveBase);
            if (absoluteBase.isPresent()) {
                effectiveBase = absoluteBase.get();
            }
        }

        Set<String> urls = new LinkedHashSet<>();
        for (Element element : doc.select(effectiveSelector)) {
            String href = element.attr("href");
            if (href == null || href.isEmpty()) {
                continue;
            }
            if (!Urls.isAbsolute(href) && effectiveBase.isEmpty()) {
                throw new IllegalArgumentException("An extracted URL: " + href
                        + " is relative and baseUrl is not set. Provide a baseUrl to automatically resolve relative URLs.");
            }
            Optional<String> resolved = effectiveBase.isEmpty() ? Optional.of(href) : Urls.tryAbsoluteUrl(href, effectiveBase);
            resolved.ifPresent(urls::add);
        }
        return new ArrayList<>(urls);
    }

    public static List<String> extractUrls(Document doc, String baseUrl) {
        return extractUrls(doc, "a", baseUrl);
    }
}
