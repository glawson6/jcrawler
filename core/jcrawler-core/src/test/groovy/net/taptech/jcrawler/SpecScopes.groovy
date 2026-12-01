package net.taptech.jcrawler

import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.core.CrawlerScope
import net.taptech.jcrawler.storage.fs.FileSystemStorageBackend

import java.nio.file.Path
import java.time.Duration

/** Test helpers building isolated crawler scopes. */
class SpecScopes {

    static CrawlerScope memory(String name = "spec") {
        return CrawlerScope.builder()
                .name(name)
                .configuration(Configuration.builder().persistStorage(false).persistStateInterval(Duration.ofHours(1)).build())
                .build()
    }

    static CrawlerScope memoryPersistingEvery(Duration interval) {
        return CrawlerScope.builder()
                .name("spec-events")
                .configuration(Configuration.builder().persistStorage(false).persistStateInterval(interval).build())
                .build()
    }

    static CrawlerScope fs(Path storageDir, boolean purgeOnStart = true) {
        return CrawlerScope.builder()
                .name("spec-fs")
                .configuration(Configuration.builder().persistStorage(true).storageDir(storageDir).purgeOnStart(purgeOnStart)
                        .persistStateInterval(Duration.ofHours(1)).build())
                .storageBackend(new FileSystemStorageBackend(storageDir))
                .build()
    }
}
