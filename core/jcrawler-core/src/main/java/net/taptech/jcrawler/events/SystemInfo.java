package net.taptech.jcrawler.events;

import java.time.Instant;
import java.util.Optional;

/**
 * Snapshot of process and system resources, emitted as {@link EventType#SYSTEM_INFO}.
 *
 * <p>Ported from packages/core/src/events/local-event-manager.ts ({@code SystemInfo}).
 */
public record SystemInfo(
        Instant createdAt,
        Optional<Double> cpuCurrentUsage,
        Optional<Boolean> isCpuOverloaded,
        Optional<Long> memTotalBytes,
        Optional<Long> memCurrentBytes) {
}
