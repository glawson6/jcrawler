package net.taptech.jcrawler.examples;

import net.taptech.jcrawler.config.Configuration;
import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.jsoup.JsoupCrawler;
import net.taptech.jcrawler.request.RequestOptions;
import net.taptech.jcrawler.request.RequestQueue;
import net.taptech.jcrawler.request.RequestSource;
import net.taptech.jcrawler.storage.Dataset;
import net.taptech.jcrawler.storage.DatasetDataOptions;
import net.taptech.jcrawler.storage.DefaultStorageBackend;
import net.taptech.jcrawler.storage.KeyValueStore;
import net.taptech.jcrawler.storage.StorageIdentifier;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Programmatic configuration and the storage API: a scope with its own storage directory, a named request queue
 * seeded up front, per-crawl state through useState, and reading the dataset back.
 */
public final class StorageAndStateExample {

    private StorageAndStateExample() {
    }

    public static void main(String[] args) {
        Configuration configuration = Configuration.builder()
                .storageDir(Path.of("./storage-example"))
                .purgeOnStart(false)                           // resume where the last run stopped
                .persistStateInterval(Duration.ofSeconds(30))
                .build();
        try (CrawlerScope scope = CrawlerScope.builder()
                .name("storage-example")
                .configuration(configuration)
                .storageBackend(DefaultStorageBackend.create(configuration))   // file system when persistStorage is true
                .build()) {

            RequestQueue queue = RequestQueue.open(scope, "docs-queue");
            queue.addRequests(List.of(
                    RequestSource.of("https://crawlee.dev/js/docs/quick-start"),
                    RequestSource.of(RequestOptions.builder("https://crawlee.dev/js/docs/guides").label("GUIDE").build())), false);

            JsoupCrawler crawler = new JsoupCrawler(JsoupCrawler.optionsBuilder()
                    .scope(scope)
                    .requestManager(queue)
                    .id("docs")                                   // state and statistics keys: CRAWLEE_STATE_docs, ...
                    .requestHandler(ctx -> {
                        Map<String, Object> state = ctx.useState(() -> Map.of("pages", 0L));
                        state.put("pages", ((Number) state.get("pages")).longValue() + 1);
                        ctx.pushData(List.of(Map.of("url", ctx.request().url(), "title", ctx.title())),
                                StorageIdentifier.name("titles"));            // a named dataset
                        ctx.getKeyValueStore().setValue("last-url", ctx.request().url());
                    })
                    .build());
            crawler.run();

            Dataset titles = Dataset.open(scope, "titles");
            titles.getData(DatasetDataOptions.builder().limit(10L).build()).items()
                    .forEach(item -> System.out.println(item.get("url") + " -> " + item.get("title")));
            titles.exportToJson("titles-export");                          // written to the default key-value store

            KeyValueStore store = KeyValueStore.open(scope, StorageIdentifier.defaultStorage());
            System.out.println("last url: " + store.getValue("last-url", String.class).orElse("none"));
            System.out.println("state: " + store.getValue("CRAWLEE_STATE_docs").orElse(Map.of()));
        }
    }
}
