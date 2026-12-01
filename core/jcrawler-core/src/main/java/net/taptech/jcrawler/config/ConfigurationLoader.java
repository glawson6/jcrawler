package net.taptech.jcrawler.config;

import net.taptech.jcrawler.core.Json;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Resolves a {@link Configuration}: explicit builder values win, then {@code JCRAWLER_*} environment
 * variables, then {@code CRAWLEE_*}, then {@code jcrawler.json} / {@code crawlee.json}, then defaults.
 * Booleans: {@code "0"} and {@code "false"} (case-insensitive) are false, anything else is true, as in
 * Crawlee's {@code coerceBoolean}.
 *
 * <p>Ported from packages/core/src/configuration.ts.
 */
public final class ConfigurationLoader {

    private static final Logger LOG = LoggerFactory.getLogger(ConfigurationLoader.class);

    /** Env suffix -> builder field (camelCase as used in crawlee.json). */
    static final Map<String, String> ENV_TO_FIELD = Map.ofEntries(
            Map.entry("PURGE_ON_START", "purgeOnStart"),
            Map.entry("AVAILABLE_MEMORY_RATIO", "availableMemoryRatio"),
            Map.entry("MEMORY_MBYTES", "memoryMbytes"),
            Map.entry("PERSIST_STATE_INTERVAL_MILLIS", "persistStateIntervalMillis"),
            Map.entry("INTERNAL_TIMEOUT", "internalTimeoutMillis"),
            Map.entry("HEADLESS", "headless"),
            Map.entry("XVFB", "xvfb"),
            Map.entry("CHROME_EXECUTABLE_PATH", "chromeExecutablePath"),
            Map.entry("DEFAULT_BROWSER_PATH", "defaultBrowserPath"),
            Map.entry("DISABLE_BROWSER_SANDBOX", "disableBrowserSandbox"),
            Map.entry("LOG_LEVEL", "logLevel"),
            Map.entry("PERSIST_STORAGE", "persistStorage"),
            Map.entry("STORAGE_DIR", "storageDir"),
            Map.entry("CONTAINERIZED", "containerized"),
            Map.entry("VERBOSE_LOG", "verboseLog"));

    private static final List<String> PREFIXES = List.of("JCRAWLER_", "CRAWLEE_");
    private static final List<String> FILES = List.of("jcrawler.json", "crawlee.json");

    private ConfigurationLoader() {
    }

    public static Configuration load(Configuration.Builder explicit, Map<String, String> env, Path workingDir) {
        Map<String, String> resolved = new LinkedHashMap<>();
        // lowest precedence first: files
        for (int i = FILES.size() - 1; i >= 0; i--) {
            Path file = workingDir.resolve(FILES.get(i));
            if (Files.isRegularFile(file)) {
                resolved.putAll(readFile(file));
            }
        }
        // then env: CRAWLEE_ then JCRAWLER_ (later puts win)
        for (int i = PREFIXES.size() - 1; i >= 0; i--) {
            String prefix = PREFIXES.get(i);
            for (Map.Entry<String, String> e : ENV_TO_FIELD.entrySet()) {
                String value = env.get(prefix + e.getKey());
                if (value != null && !value.isBlank()) {
                    resolved.put(e.getValue(), value.trim());
                }
            }
        }
        Configuration.Builder b = explicit;
        apply(b, resolved);
        b.raw(resolved);
        return b.build();
    }

    private static Map<String, String> readFile(Path file) {
        Map<String, String> out = new LinkedHashMap<>();
        try {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            if (text.startsWith("﻿")) {
                text = text.substring(1);
            }
            JsonNode node = Json.parseTreeLenient(text);
            node.properties().forEach(entry -> {
                JsonNode v = entry.getValue();
                if (!v.isNull()) {
                    out.put(entry.getKey(), v.isValueNode() ? v.asString() : v.toString());
                }
            });
        } catch (IOException | RuntimeException e) {
            LOG.warn("Could not read configuration file {}: {}", file, e.getMessage());
        }
        return out;
    }

    private static void apply(Configuration.Builder b, Map<String, String> values) {
        set(b, values, "purgeOnStart", v -> b.purgeOnStart(bool(v)));
        set(b, values, "maxUsedCpuRatio", v -> b.maxUsedCpuRatio(Double.parseDouble(v)));
        set(b, values, "availableMemoryRatio", v -> b.availableMemoryRatio(Double.parseDouble(v)));
        set(b, values, "memoryMbytes", v -> b.memoryMbytes(Long.parseLong(v)));
        set(b, values, "persistStateIntervalMillis", v -> b.persistStateInterval(Duration.ofMillis(Long.parseLong(v))), "persistStateInterval");
        set(b, values, "internalTimeoutMillis", v -> b.internalTimeout(Duration.ofMillis(Long.parseLong(v))), "internalTimeout");
        set(b, values, "systemInfoIntervalMillis", v -> b.systemInfoInterval(Duration.ofMillis(Long.parseLong(v))), "systemInfoInterval");
        set(b, values, "headless", v -> b.headless(bool(v)));
        set(b, values, "xvfb", v -> b.xvfb(bool(v)));
        set(b, values, "chromeExecutablePath", v -> b.chromeExecutablePath(Path.of(v)));
        set(b, values, "defaultBrowserPath", v -> b.defaultBrowserPath(Path.of(v)));
        set(b, values, "disableBrowserSandbox", v -> b.disableBrowserSandbox(bool(v)));
        set(b, values, "logLevel", b::logLevel);
        set(b, values, "persistStorage", v -> b.persistStorage(bool(v)));
        set(b, values, "storageDir", v -> b.storageDir(Path.of(v)));
        set(b, values, "containerized", v -> b.containerized(bool(v)));
        set(b, values, "verboseLog", v -> b.verboseLog(bool(v)));
    }

    private static void set(Configuration.Builder b, Map<String, String> values, String key, java.util.function.Consumer<String> setter) {
        set(b, values, key, setter, key);
    }

    private static void set(Configuration.Builder b, Map<String, String> values, String key, java.util.function.Consumer<String> setter, String field) {
        String v = values.get(key);
        if (v == null || b.isSet(field)) {
            return;
        }
        try {
            setter.accept(v);
        } catch (RuntimeException e) {
            LOG.warn("Ignoring invalid configuration value {}={}: {}", key, v, e.getMessage());
        }
    }

    static boolean bool(String v) {
        String s = v.trim().toLowerCase(Locale.ROOT);
        return !(s.equals("0") || s.equals("false"));
    }

    /** Resolves the effective internal timeout: config value, else max(2 x handler timeout, 5 minutes). */
    public static Duration internalTimeout(Configuration configuration, Duration handlerTimeout) {
        Optional<Duration> configured = configuration.internalTimeout();
        if (configured.isPresent()) {
            return configured.get();
        }
        Duration twice = handlerTimeout.multipliedBy(2);
        Duration floor = Duration.ofMinutes(5);
        return twice.compareTo(floor) > 0 ? twice : floor;
    }
}
