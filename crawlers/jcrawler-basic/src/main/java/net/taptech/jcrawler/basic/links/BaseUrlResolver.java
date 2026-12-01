package net.taptech.jcrawler.basic.links;

import net.taptech.jcrawler.utils.url.EnqueueStrategy;
import net.taptech.jcrawler.utils.url.Urls;

import java.net.URI;
import java.util.Optional;

/**
 * Resolves the base URL that {@code enqueueLinks()} filters against: a user-provided base always wins; with
 * {@link EnqueueStrategy#ALL} the final (post-redirect) origin; with {@link EnqueueStrategy#SAME_DOMAIN} the final
 * origin when its registrable domain matches the original's, else the original origin; otherwise the original
 * origin.
 *
 * <p>Ported from packages/basic-crawler/src/internals/enqueue-links/enqueue-links.ts
 * ({@code resolveBaseUrlForEnqueueLinksFiltering}).
 */
public final class BaseUrlResolver {

    private BaseUrlResolver() {
    }

    public static String resolve(Optional<EnqueueStrategy> strategy, Optional<String> userProvidedBaseUrl,
                                 String originalRequestUrl, Optional<String> finalRequestUrl) {
        if (userProvidedBaseUrl.isPresent()) {
            return userProvidedBaseUrl.get();
        }
        String originalOrigin = Urls.origin(URI.create(originalRequestUrl));
        String finalOrigin = Urls.origin(URI.create(finalRequestUrl.orElse(originalRequestUrl)));
        EnqueueStrategy s = strategy.orElse(null);
        if (s == EnqueueStrategy.ALL) {
            return finalOrigin;
        }
        if (s == EnqueueStrategy.SAME_DOMAIN) {
            String originalDomain = Urls.registrableDomain(URI.create(originalOrigin).getHost());
            String finalDomain = Urls.registrableDomain(URI.create(finalOrigin).getHost());
            return originalDomain.equals(finalDomain) ? finalOrigin : originalOrigin;
        }
        return originalOrigin;
    }
}
