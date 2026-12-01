package net.taptech.jcrawler.events;

import net.taptech.jcrawler.config.Configuration;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.OperatingSystemMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Measures memory and CPU for {@link SystemInfo}. Memory = JVM heap + non-heap used plus any registered
 * external memory (browser processes). Total memory = cgroup v2/v1 limit if present, else the OS total
 * (the JDK is container-aware). CPU load from the OS bean; overloaded when above
 * {@link Configuration#maxUsedCpuRatio()}.
 *
 * <p>Ported from packages/core/src/system-info/*.
 */
public class SystemInfoProbe {

    private final Configuration configuration;
    private final Map<String, LongSupplier> externalMemory = new ConcurrentHashMap<>();
    private final MemoryMXBean memory = ManagementFactory.getMemoryMXBean();
    private final OperatingSystemMXBean os = ManagementFactory.getOperatingSystemMXBean();

    public SystemInfoProbe(Configuration configuration) {
        this.configuration = configuration;
    }

    /** Lets browser pools report RSS of child processes (bytes). */
    public void registerExternalMemory(String id, LongSupplier bytes) {
        externalMemory.put(id, bytes);
    }

    public void unregisterExternalMemory(String id) {
        externalMemory.remove(id);
    }

    public SystemInfo snapshot() {
        long used = memory.getHeapMemoryUsage().getUsed() + Math.max(0, memory.getNonHeapMemoryUsage().getUsed());
        for (LongSupplier s : externalMemory.values()) {
            try {
                used += Math.max(0, s.getAsLong());
            } catch (RuntimeException ignored) {
                // best effort
            }
        }
        Optional<Long> total = totalMemoryBytes();
        Optional<Double> cpu = cpuLoad();
        Optional<Boolean> overloaded = cpu.map(c -> c > configuration.maxUsedCpuRatio());
        return new SystemInfo(Instant.now(), cpu, overloaded, total, Optional.of(used));
    }

    public boolean isContainerized() {
        if (configuration.containerized().isPresent()) {
            return configuration.containerized().get();
        }
        if (Files.exists(Path.of("/.dockerenv"))) {
            return true;
        }
        try {
            Path cgroup = Path.of("/proc/1/cgroup");
            if (Files.isReadable(cgroup)) {
                String s = Files.readString(cgroup);
                return s.contains("docker") || s.contains("kubepods") || s.contains("containerd");
            }
        } catch (IOException ignored) {
            // fall through
        }
        return false;
    }

    public Optional<Long> totalMemoryBytes() {
        Optional<Long> cgroup = readCgroupLimit();
        if (cgroup.isPresent()) {
            return cgroup;
        }
        if (os instanceof com.sun.management.OperatingSystemMXBean sun) {
            long total = sun.getTotalMemorySize();
            return total > 0 ? Optional.of(total) : Optional.empty();
        }
        return Optional.empty();
    }

    private Optional<Long> readCgroupLimit() {
        for (String file : new String[] {"/sys/fs/cgroup/memory.max", "/sys/fs/cgroup/memory/memory.limit_in_bytes"}) {
            Path p = Path.of(file);
            if (!Files.isReadable(p)) {
                continue;
            }
            try {
                String s = Files.readString(p).trim();
                if (s.equals("max")) {
                    return Optional.empty();
                }
                long v = Long.parseLong(s);
                if (v > 0 && v < Long.MAX_VALUE / 2) {
                    return Optional.of(v);
                }
            } catch (IOException | NumberFormatException ignored) {
                // try next
            }
        }
        return Optional.empty();
    }

    public Optional<Double> cpuLoad() {
        if (os instanceof com.sun.management.OperatingSystemMXBean sun) {
            double load = sun.getCpuLoad();
            if (load < 0) {
                load = sun.getProcessCpuLoad();
            }
            return load < 0 ? Optional.empty() : Optional.of(load);
        }
        return Optional.empty();
    }
}
