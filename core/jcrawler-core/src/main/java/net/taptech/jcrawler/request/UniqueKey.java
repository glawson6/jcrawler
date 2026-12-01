package net.taptech.jcrawler.request;

import net.taptech.jcrawler.core.Log;
import net.taptech.jcrawler.utils.Hashing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Computes a request's {@code uniqueKey} exactly as Crawlee does.
 *
 * <p>Ported from packages/core/src/request.ts ({@code computeUniqueKey}).
 */
public final class UniqueKey {

    private static final Logger LOG = LoggerFactory.getLogger(UniqueKey.class);

    private UniqueKey() {
    }

    public static String compute(String url, HttpMethod method, byte[] payload, boolean keepUrlFragment,
                                 boolean useExtendedUniqueKey, boolean alwaysEnqueue) {
        String normalized = UrlNormalizer.normalize(url, keepUrlFragment).orElse(url);
        String key;
        if (useExtendedUniqueKey) {
            String payloadHash = payload == null || payload.length == 0 ? "" : Hashing.payloadHash(payload);
            key = method.name() + "|" + payloadHash + "|" + normalized;
        } else {
            if (method != HttpMethod.GET && payload != null && payload.length > 0) {
                Log.warnOnce(LOG, "We have encountered a " + method + " Request with a payload. "
                        + "This is fine. Just letting you know that if your requests point to the same URL and differ only "
                        + "in method and payload, you should see the useExtendedUniqueKey option of Request constructor.");
            }
            key = normalized;
        }
        if (alwaysEnqueue) {
            key = Hashing.randomObjectId(17) + "|" + key;
        }
        return key;
    }
}
