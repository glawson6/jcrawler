package net.taptech.jcrawler.cli.commands;

import net.taptech.jcrawler.cli.CliSupport;
import net.taptech.jcrawler.cli.CliSupport.OutputFormat;
import net.taptech.jcrawler.config.Configuration;
import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.core.Json;
import net.taptech.jcrawler.storage.Dataset;
import net.taptech.jcrawler.storage.DatasetExportOptions;
import net.taptech.jcrawler.storage.KeyValueStore;
import net.taptech.jcrawler.storage.StorageIdentifier;
import net.taptech.jcrawler.storage.Storages;
import net.taptech.jcrawler.request.RequestQueue;
import org.springframework.shell.core.command.annotation.Command;
import org.springframework.shell.core.command.annotation.Option;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * {@code jcrawler storage ls|export|purge}: inspect and manage the local {@code ./storage} directory.
 */
@Component
public class StorageCommand {

    private static final String[] TYPES = {"datasets", "key_value_stores", "request_queues"};

    private final PrintStream stdout;

    public StorageCommand() {
        this(System.out);
    }

    StorageCommand(PrintStream stdout) {
        this.stdout = stdout;
    }

    @Command(name = "storage ls", alias = "storage-ls", description = "List datasets, key-value stores and request queues in the storage directory")
    public String ls(@Option(longName = "storage-dir", defaultValue = "", description = "Storage directory") String storageDir) {
        Path root = CliSupport.configuration(CliSupport.blankToEmpty(storageDir).map(Path::of), false, Optional.empty()).storageDir();
        if (!Files.isDirectory(root)) {
            return "No storage directory at " + root.toAbsolutePath();
        }
        StringBuilder sb = new StringBuilder("Storage: ").append(root.toAbsolutePath()).append('\n');
        for (String type : TYPES) {
            Path dir = root.resolve(type);
            if (!Files.isDirectory(dir)) {
                continue;
            }
            sb.append(type).append(":\n");
            for (Path store : listDirs(dir)) {
                Path meta = store.resolve("__metadata__.json");
                String details = "";
                if (Files.exists(meta)) {
                    try {
                        JsonNode m = Json.parseTreeLenient(Files.readString(meta));
                        details = switch (type) {
                            case "datasets" -> m.path("itemCount").asText("?") + " items";
                            case "request_queues" -> m.path("handledRequestCount").asText("?") + "/" + m.path("totalRequestCount").asText("?") + " handled";
                            default -> countFiles(store) + " keys";
                        };
                        details += ", modified " + m.path("modifiedAt").asText("");
                    } catch (IOException | RuntimeException e) {
                        details = "(unreadable metadata)";
                    }
                } else {
                    details = "(no metadata, not managed)";
                }
                sb.append(String.format("  %-24s %s%n", store.getFileName(), details));
            }
        }
        return sb.toString().stripTrailing();
    }

    @Command(name = "storage export", alias = "storage-export", description = "Export a dataset as json, ndjson or csv")
    public String export(
            @Option(longName = "dataset", defaultValue = "default", description = "Dataset id or name") String dataset,
            @Option(longName = "format", defaultValue = "json", description = "json, ndjson or csv") String format,
            @Option(longName = "out", defaultValue = "", description = "Output file (default: stdout)") String out,
            @Option(longName = "storage-dir", defaultValue = "", description = "Storage directory") String storageDir) {
        Configuration configuration = CliSupport.configuration(CliSupport.blankToEmpty(storageDir).map(Path::of), false, Optional.empty());
        List<Map<String, Object>> items;
        try (CrawlerScope scope = CliSupport.scope(configuration)) {
            Dataset ds = "default".equals(dataset) ? Dataset.open(scope, StorageIdentifier.defaultStorage()) : Dataset.open(scope, dataset);
            items = ds.export(DatasetExportOptions.defaults());
        }
        Optional<Path> file = CliSupport.blankToEmpty(out).map(Path::of);
        CliSupport.writeItems(items, OutputFormat.parse(format), file, stdout);
        return file.map(f -> "Exported " + items.size() + " items to " + f.toAbsolutePath()).orElse(null);
    }

    @Command(name = "storage purge", alias = "storage-purge", description = "Purge the default (unnamed) dataset, request queue and key-value store, like a crawler start does")
    public String purge(
            @Option(longName = "all", defaultValue = "false", description = "Also drop named storages") boolean all,
            @Option(longName = "storage-dir", defaultValue = "", description = "Storage directory") String storageDir) {
        Configuration configuration = CliSupport.configuration(CliSupport.blankToEmpty(storageDir).map(Path::of), true, Optional.empty());
        try (CrawlerScope scope = CliSupport.scope(configuration)) {
            Storages.purgeDefaultStorages(scope, false);
            if (all) {
                Path root = configuration.storageDir();
                for (String type : TYPES) {
                    for (Path store : listDirs(root.resolve(type))) {
                        String name = store.getFileName().toString();
                        if (name.equals("default")) {
                            continue;
                        }
                        switch (type) {
                            case "datasets" -> Dataset.open(scope, name).drop();
                            case "key_value_stores" -> KeyValueStore.open(scope, name).drop();
                            default -> RequestQueue.open(scope, name).drop();
                        }
                    }
                }
            }
        }
        return "Purged default storages in " + configuration.storageDir().toAbsolutePath() + (all ? " and dropped named storages." : ".");
    }

    private static List<Path> listDirs(Path dir) {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(dir)) {
            List<Path> dirs = new ArrayList<>(s.filter(Files::isDirectory).filter(p -> !p.getFileName().toString().startsWith(".")).toList());
            dirs.sort(null);
            return dirs;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static long countFiles(Path dir) {
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(Files::isRegularFile).filter(p -> !p.getFileName().toString().endsWith("__metadata__.json")).count();
        } catch (IOException e) {
            return 0;
        }
    }
}
