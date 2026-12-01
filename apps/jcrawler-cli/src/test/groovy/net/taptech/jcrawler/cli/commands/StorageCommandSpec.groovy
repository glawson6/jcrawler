package net.taptech.jcrawler.cli.commands

import net.taptech.jcrawler.cli.CliSupport
import net.taptech.jcrawler.core.CrawlerScope
import net.taptech.jcrawler.storage.Dataset
import net.taptech.jcrawler.storage.KeyValueStore
import net.taptech.jcrawler.storage.StorageIdentifier
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path

class StorageCommandSpec extends Specification {

    @TempDir
    Path tmp

    def "ls, export and purge work on a file-system storage directory"() {
        given:
        Path storage = tmp.resolve("storage")
        CrawlerScope scope = CliSupport.scope(CliSupport.configuration(Optional.of(storage), false, Optional.empty()))
        Dataset.open(scope, StorageIdentifier.defaultStorage()).pushData([[a: 1, b: "x"], [a: 2, b: "y"]])
        KeyValueStore.open(scope, StorageIdentifier.defaultStorage()).setValue("INPUT", [start: "https://example.com"])
        KeyValueStore.open(scope, StorageIdentifier.defaultStorage()).setValue("OTHER", "value")
        scope.close()
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        StorageCommand command = new StorageCommand(new PrintStream(out, true, "UTF-8"))

        when:
        String listing = command.ls(storage.toString())

        then:
        listing.contains("datasets:")
        listing.contains("2 items")

        when:
        command.export("default", "csv", "", storage.toString())

        then:
        out.toString("UTF-8").readLines()[0] == "a,b"
        out.toString("UTF-8").readLines().size() == 3

        when:
        String purged = command.purge(false, storage.toString())

        then:
        purged.startsWith("Purged")
        !Files.exists(storage.resolve("datasets/default/000000001.json"))
        !Files.exists(storage.resolve("key_value_stores/default/OTHER")) && !Files.exists(storage.resolve("key_value_stores/default/OTHER.json"))
        Files.exists(storage.resolve("key_value_stores/default/__metadata__.json"))
    }
}
