package net.taptech.jcrawler.request;

/**
 * Fixed-size, direct-mapped cache from a request cache key to the backend-assigned request id. A hash
 * collision overwrites a slot (an occasional harmless re-submission) but never produces a false hit.
 *
 * <p>Ported from packages/core/src/storages/request-dedup-cache.ts.
 */
public final class RequestDeduplicationCache {

    public static final int DEFAULT_SIZE = 1_000_000;

    private final int size;
    private String[] keys;
    private String[] ids;

    public RequestDeduplicationCache() {
        this(DEFAULT_SIZE);
    }

    public RequestDeduplicationCache(int size) {
        if (size <= 0) {
            throw new IllegalArgumentException("size must be positive");
        }
        this.size = size;
        this.keys = new String[size];
        this.ids = new String[size];
    }

    public synchronized String get(String cacheKey) {
        int index = indexOf(cacheKey);
        return cacheKey.equals(keys[index]) ? ids[index] : null;
    }

    public synchronized void add(String cacheKey, String requestId) {
        int index = indexOf(cacheKey);
        keys[index] = cacheKey;
        ids[index] = requestId;
    }

    public synchronized void clear() {
        keys = new String[size];
        ids = new String[size];
    }

    /** FNV-1a over UTF-16 code units, like the TypeScript original. */
    private int indexOf(String cacheKey) {
        int hash = 0x811c9dc5;
        for (int i = 0; i < cacheKey.length(); i++) {
            hash ^= cacheKey.charAt(i);
            hash *= 0x01000193;
        }
        return (int) (Integer.toUnsignedLong(hash) % size);
    }
}
