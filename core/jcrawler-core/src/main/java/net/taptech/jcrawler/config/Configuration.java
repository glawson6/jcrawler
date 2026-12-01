package net.taptech.jcrawler.config;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable crawler configuration. Resolution order (see {@link ConfigurationLoader}): explicit builder
 * values, then {@code JCRAWLER_*} environment variables, then {@code CRAWLEE_*}, then
 * {@code jcrawler.json} / {@code crawlee.json} in the working directory, then defaults.
 *
 * <p>Ported from packages/core/src/configuration.ts.
 */
public record Configuration(
        boolean purgeOnStart,
        double maxUsedCpuRatio,
        double availableMemoryRatio,
        Optional<Long> memoryMbytes,
        Duration persistStateInterval,
        Optional<Duration> internalTimeout,
        Duration systemInfoInterval,
        boolean headless,
        boolean xvfb,
        Optional<Path> chromeExecutablePath,
        Optional<Path> defaultBrowserPath,
        boolean disableBrowserSandbox,
        Optional<String> logLevel,
        boolean persistStorage,
        Path storageDir,
        Optional<Boolean> containerized,
        boolean verboseLog,
        Map<String, String> raw) {

    public Configuration {
        Objects.requireNonNull(memoryMbytes, "memoryMbytes");
        Objects.requireNonNull(persistStateInterval, "persistStateInterval");
        Objects.requireNonNull(internalTimeout, "internalTimeout");
        Objects.requireNonNull(systemInfoInterval, "systemInfoInterval");
        Objects.requireNonNull(chromeExecutablePath, "chromeExecutablePath");
        Objects.requireNonNull(defaultBrowserPath, "defaultBrowserPath");
        Objects.requireNonNull(logLevel, "logLevel");
        Objects.requireNonNull(storageDir, "storageDir");
        Objects.requireNonNull(containerized, "containerized");
        raw = raw == null ? Map.of() : Map.copyOf(raw);
    }

    /** Loads from the real environment and working directory. */
    public static Configuration load() {
        return ConfigurationLoader.load(builder(), System.getenv(), Path.of("").toAbsolutePath());
    }

    public static Configuration defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public Builder toBuilder() {
        Builder b = new Builder();
        b.purgeOnStart = purgeOnStart;
        b.maxUsedCpuRatio = maxUsedCpuRatio;
        b.availableMemoryRatio = availableMemoryRatio;
        b.memoryMbytes = memoryMbytes.orElse(null);
        b.persistStateInterval = persistStateInterval;
        b.internalTimeout = internalTimeout.orElse(null);
        b.systemInfoInterval = systemInfoInterval;
        b.headless = headless;
        b.xvfb = xvfb;
        b.chromeExecutablePath = chromeExecutablePath.orElse(null);
        b.defaultBrowserPath = defaultBrowserPath.orElse(null);
        b.disableBrowserSandbox = disableBrowserSandbox;
        b.logLevel = logLevel.orElse(null);
        b.persistStorage = persistStorage;
        b.storageDir = storageDir;
        b.containerized = containerized.orElse(null);
        b.verboseLog = verboseLog;
        b.raw = raw;
        return b;
    }

    public static final class Builder {
        Boolean purgeOnStart;
        Double maxUsedCpuRatio;
        Double availableMemoryRatio;
        Long memoryMbytes;
        Duration persistStateInterval;
        Duration internalTimeout;
        Duration systemInfoInterval;
        Boolean headless;
        Boolean xvfb;
        Path chromeExecutablePath;
        Path defaultBrowserPath;
        Boolean disableBrowserSandbox;
        String logLevel;
        Boolean persistStorage;
        Path storageDir;
        Boolean containerized;
        Boolean verboseLog;
        Map<String, String> raw = Map.of();

        Builder() {
        }

        public Builder purgeOnStart(boolean v) { purgeOnStart = v; return this; }
        public Builder maxUsedCpuRatio(double v) { maxUsedCpuRatio = v; return this; }
        public Builder availableMemoryRatio(double v) { availableMemoryRatio = v; return this; }
        public Builder memoryMbytes(Long v) { memoryMbytes = v; return this; }
        public Builder persistStateInterval(Duration v) { persistStateInterval = v; return this; }
        public Builder internalTimeout(Duration v) { internalTimeout = v; return this; }
        public Builder systemInfoInterval(Duration v) { systemInfoInterval = v; return this; }
        public Builder headless(boolean v) { headless = v; return this; }
        public Builder xvfb(boolean v) { xvfb = v; return this; }
        public Builder chromeExecutablePath(Path v) { chromeExecutablePath = v; return this; }
        public Builder defaultBrowserPath(Path v) { defaultBrowserPath = v; return this; }
        public Builder disableBrowserSandbox(boolean v) { disableBrowserSandbox = v; return this; }
        public Builder logLevel(String v) { logLevel = v; return this; }
        public Builder persistStorage(boolean v) { persistStorage = v; return this; }
        public Builder storageDir(Path v) { storageDir = v; return this; }
        public Builder containerized(Boolean v) { containerized = v; return this; }
        public Builder verboseLog(boolean v) { verboseLog = v; return this; }
        Builder raw(Map<String, String> v) { raw = v; return this; }

        boolean isSet(String field) {
            return switch (field) {
                case "purgeOnStart" -> purgeOnStart != null;
                case "maxUsedCpuRatio" -> maxUsedCpuRatio != null;
                case "availableMemoryRatio" -> availableMemoryRatio != null;
                case "memoryMbytes" -> memoryMbytes != null;
                case "persistStateInterval" -> persistStateInterval != null;
                case "internalTimeout" -> internalTimeout != null;
                case "systemInfoInterval" -> systemInfoInterval != null;
                case "headless" -> headless != null;
                case "xvfb" -> xvfb != null;
                case "chromeExecutablePath" -> chromeExecutablePath != null;
                case "defaultBrowserPath" -> defaultBrowserPath != null;
                case "disableBrowserSandbox" -> disableBrowserSandbox != null;
                case "logLevel" -> logLevel != null;
                case "persistStorage" -> persistStorage != null;
                case "storageDir" -> storageDir != null;
                case "containerized" -> containerized != null;
                case "verboseLog" -> verboseLog != null;
                default -> throw new IllegalArgumentException(field);
            };
        }

        public Configuration build() {
            double cpu = maxUsedCpuRatio == null ? 0.95 : maxUsedCpuRatio;
            double mem = availableMemoryRatio == null ? 0.25 : availableMemoryRatio;
            if (cpu <= 0 || cpu > 1) {
                throw new IllegalArgumentException("maxUsedCpuRatio must be in (0, 1]");
            }
            if (mem <= 0 || mem > 1) {
                throw new IllegalArgumentException("availableMemoryRatio must be in (0, 1]");
            }
            if (memoryMbytes != null && memoryMbytes <= 0) {
                throw new IllegalArgumentException("memoryMbytes must be positive");
            }
            return new Configuration(
                    purgeOnStart == null || purgeOnStart,
                    cpu,
                    mem,
                    Optional.ofNullable(memoryMbytes),
                    persistStateInterval == null ? Duration.ofMillis(60_000) : persistStateInterval,
                    Optional.ofNullable(internalTimeout),
                    systemInfoInterval == null ? Duration.ofMillis(1_000) : systemInfoInterval,
                    headless == null || headless,
                    xvfb != null && xvfb,
                    Optional.ofNullable(chromeExecutablePath),
                    Optional.ofNullable(defaultBrowserPath),
                    disableBrowserSandbox != null && disableBrowserSandbox,
                    Optional.ofNullable(logLevel),
                    persistStorage == null || persistStorage,
                    storageDir == null ? Path.of("./storage") : storageDir,
                    Optional.ofNullable(containerized),
                    verboseLog != null && verboseLog,
                    raw);
        }
    }
}
