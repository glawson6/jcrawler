package net.taptech.jcrawler.cli;

import net.taptech.jcrawler.config.Configuration;
import net.taptech.jcrawler.config.ConfigurationLoader;
import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.core.Json;
import net.taptech.jcrawler.storage.DefaultStorageBackend;
import net.taptech.jcrawler.utils.CsvWriter;

import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Shared helpers of the CLI commands: configuration from env + switches, scopes, and item output. */
public final class CliSupport {

    private CliSupport() {
    }

    /** Output formats of the {@code crawl} and {@code storage export} commands. */
    public enum OutputFormat {
        JSON, NDJSON, CSV, NONE;

        public static OutputFormat parse(String value) {
            return valueOf(value.trim().toUpperCase(Locale.ROOT));
        }
    }

    /** Loads the configuration from {@code CRAWLEE_*}/{@code JCRAWLER_*} env vars and config files, then applies switches. */
    public static Configuration configuration(Optional<Path> storageDir, boolean purge, Optional<Boolean> headless) {
        Configuration.Builder builder = Configuration.builder();
        storageDir.ifPresent(d -> builder.storageDir(d.toAbsolutePath()));
        if (!purge) {
            builder.purgeOnStart(false);
        }
        headless.ifPresent(builder::headless);
        return ConfigurationLoader.load(builder, System.getenv(), Path.of("").toAbsolutePath());
    }

    public static CrawlerScope scope(Configuration configuration) {
        return CrawlerScope.builder().name("cli").configuration(configuration)
                .storageBackend(DefaultStorageBackend.create(configuration)).build();
    }

    /** Splits a comma-separated switch value; empty when blank. */
    public static List<String> commaList(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String part : value.split(",")) {
            if (!part.isBlank()) {
                out.add(part.trim());
            }
        }
        return out;
    }

    public static Optional<String> blankToEmpty(String value) {
        return value == null || value.isBlank() ? Optional.empty() : Optional.of(value.trim());
    }

    /** Writes items as JSON (array, 4-space indent), NDJSON or CSV to a file or stdout. */
    public static void writeItems(List<Map<String, Object>> items, OutputFormat format, Optional<Path> file, PrintStream stdout) {
        if (format == OutputFormat.NONE) {
            return;
        }
        String text = render(items, format);
        if (file.isPresent()) {
            try {
                if (file.get().getParent() != null) {
                    Files.createDirectories(file.get().getParent());
                }
                Files.writeString(file.get(), text, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        } else {
            stdout.print(text);
            stdout.flush();
        }
    }

    public static String render(List<Map<String, Object>> items, OutputFormat format) {
        return switch (format) {
            case JSON -> Json.mapper().writer().with(Json.prettyPrinter()
                    .withObjectIndenter(new tools.jackson.core.util.DefaultIndenter("    ", "\n"))
                    .withArrayIndenter(new tools.jackson.core.util.DefaultIndenter("    ", "\n"))).writeValueAsString(items) + "\n";
            case NDJSON -> {
                StringBuilder sb = new StringBuilder();
                for (Map<String, Object> item : items) {
                    sb.append(Json.stringify(item)).append('\n');
                }
                yield sb.toString();
            }
            case CSV -> items.isEmpty() ? "" : CsvWriter.write(items, true);
            case NONE -> "";
        };
    }

    public static String join(String... parts) {
        return String.join(" ", Arrays.asList(parts));
    }
}
