package net.taptech.jcrawler.basic.autoscaling;

import java.util.Map;

/**
 * Aggregated verdict of all load signals.
 *
 * <p>Ported from packages/core/src/events/local-event-manager.ts ({@code SystemInfo}, the status part).
 */
public record SystemStatusInfo(
        boolean isSystemIdle,
        LoadSignalInfo memInfo,
        LoadSignalInfo schedulerLagInfo,
        LoadSignalInfo cpuInfo,
        LoadSignalInfo storageBackendInfo,
        Map<String, LoadSignalInfo> loadSignalInfo) {

    public static SystemStatusInfo idle() {
        return new SystemStatusInfo(true, LoadSignalInfo.idle(), LoadSignalInfo.idle(), LoadSignalInfo.idle(), LoadSignalInfo.idle(), Map.of());
    }
}
