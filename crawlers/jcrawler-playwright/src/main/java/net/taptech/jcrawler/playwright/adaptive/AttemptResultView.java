package net.taptech.jcrawler.playwright.adaptive;

import net.taptech.jcrawler.storage.DefaultStorageTransaction;

import java.util.List;
import java.util.Map;

/** What one attempt wrote: dataset items, enqueued URLs and key-value store changes (the port of {@code StorageTransactionView}). */
public record AttemptResultView(List<Map<String, Object>> datasetItems, List<String> enqueuedUrls, Map<String, Object> keyValueStoreChanges) {

    public AttemptResultView {
        datasetItems = datasetItems == null ? List.of() : List.copyOf(datasetItems);
        enqueuedUrls = enqueuedUrls == null ? List.of() : List.copyOf(enqueuedUrls);
        keyValueStoreChanges = keyValueStoreChanges == null ? Map.of() : Map.copyOf(keyValueStoreChanges);
    }

    public static AttemptResultView of(DefaultStorageTransaction tx) {
        return new AttemptResultView(tx.datasetItems(), tx.enqueuedUrls(), tx.keyValueStoreChanges());
    }
}
