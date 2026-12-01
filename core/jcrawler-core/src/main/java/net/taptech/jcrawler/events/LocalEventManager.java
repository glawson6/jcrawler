package net.taptech.jcrawler.events;

import net.taptech.jcrawler.config.Configuration;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * {@link EventManager} that additionally emits {@link EventType#SYSTEM_INFO} every
 * {@code systemInfoInterval} while at least one listener is registered.
 *
 * <p>Ported from packages/core/src/events/local-event-manager.ts.
 */
public class LocalEventManager extends EventManager {

    private final ScheduledExecutorService scheduler;
    private final Duration systemInfoInterval;
    private final SystemInfoProbe probe;
    private volatile ScheduledFuture<?> systemInfoTimer;

    public LocalEventManager(ExecutorService listenerExecutor, ScheduledExecutorService scheduler,
                             Configuration configuration, SystemInfoProbe probe) {
        super(listenerExecutor, scheduler, configuration.persistStateInterval());
        this.scheduler = scheduler;
        this.systemInfoInterval = configuration.systemInfoInterval();
        this.probe = probe;
    }

    public SystemInfoProbe probe() {
        return probe;
    }

    @Override
    protected void onInit() {
        long millis = Math.max(1, systemInfoInterval.toMillis());
        systemInfoTimer = scheduler.scheduleAtFixedRate(() -> {
            if (listenerCount(EventType.SYSTEM_INFO) > 0) {
                emit(EventType.SYSTEM_INFO, probe.snapshot());
            }
        }, millis, millis, TimeUnit.MILLISECONDS);
    }

    @Override
    protected void onStop() {
        ScheduledFuture<?> t = systemInfoTimer;
        if (t != null) {
            t.cancel(false);
            systemInfoTimer = null;
        }
    }
}
