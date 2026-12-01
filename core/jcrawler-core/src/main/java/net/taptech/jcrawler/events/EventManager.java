package net.taptech.jcrawler.events;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Typed event bus. Listeners run on the virtual-thread executor and are tracked so that
 * {@link #waitForAllListenersToComplete()} can join them; listener failures are logged, never propagated.
 * {@link #init()} starts the periodic {@link EventType#PERSIST_STATE} timer; {@link #close()} stops it,
 * emits one final persist-state event and waits for listeners.
 *
 * <p>Ported from packages/core/src/events/event-manager.ts.
 */
public class EventManager implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(EventManager.class);

    private final ExecutorService listenerExecutor;
    private final ScheduledExecutorService scheduler;
    private final Duration persistStateInterval;
    private final Map<EventType, List<Listener<?>>> listeners = new ConcurrentHashMap<>();
    private final AtomicInteger inFlight = new AtomicInteger();
    private final Object inFlightLock = new Object();
    private volatile boolean initialized;
    private volatile ScheduledFuture<?> persistStateTimer;

    public EventManager(ExecutorService listenerExecutor, ScheduledExecutorService scheduler, Duration persistStateInterval) {
        this.listenerExecutor = listenerExecutor;
        this.scheduler = scheduler;
        this.persistStateInterval = persistStateInterval;
    }

    public synchronized void init() {
        if (initialized) {
            return;
        }
        initialized = true;
        long millis = persistStateInterval.toMillis();
        persistStateTimer = scheduler.scheduleAtFixedRate(
                () -> emit(EventType.PERSIST_STATE, new PersistStateEvent(false)), millis, millis, TimeUnit.MILLISECONDS);
        onInit();
    }

    /** Hook for subclasses. */
    protected void onInit() {
    }

    /** Hook for subclasses. */
    protected void onStop() {
    }

    public boolean isInitialized() {
        return initialized;
    }

    /** Stops timers without emitting. */
    public synchronized void stop() {
        if (!initialized) {
            return;
        }
        initialized = false;
        ScheduledFuture<?> t = persistStateTimer;
        if (t != null) {
            t.cancel(false);
            persistStateTimer = null;
        }
        onStop();
    }

    /** Stops timers, emits a final {@link EventType#PERSIST_STATE} and waits for all listeners. */
    @Override
    public void close() {
        boolean wasInitialized = initialized;
        stop();
        if (wasInitialized) {
            emit(EventType.PERSIST_STATE, new PersistStateEvent(false));
        }
        waitForAllListenersToComplete();
    }

    public <T> Subscription on(EventType type, Class<T> payloadType, Consumer<T> listener) {
        Listener<T> l = new Listener<>(payloadType, listener);
        listeners.computeIfAbsent(type, k -> new CopyOnWriteArrayList<>()).add(l);
        return () -> off(type, l);
    }

    private void off(EventType type, Listener<?> l) {
        List<Listener<?>> list = listeners.get(type);
        if (list != null) {
            list.remove(l);
        }
    }

    public int listenerCount(EventType type) {
        List<Listener<?>> list = listeners.get(type);
        return list == null ? 0 : list.size();
    }

    public void emit(EventType type, Object payload) {
        List<Listener<?>> list = listeners.get(type);
        if (list == null || list.isEmpty()) {
            return;
        }
        for (Listener<?> l : list) {
            inFlight.incrementAndGet();
            listenerExecutor.execute(() -> {
                try {
                    l.accept(payload);
                } catch (Throwable t) {
                    LOG.warn("Event listener for {} failed: {}", type.value(), t.toString(), t);
                } finally {
                    synchronized (inFlightLock) {
                        inFlight.decrementAndGet();
                        inFlightLock.notifyAll();
                    }
                }
            });
        }
    }

    /** Blocks until every listener invocation that was in flight has finished. */
    public void waitForAllListenersToComplete() {
        synchronized (inFlightLock) {
            while (inFlight.get() > 0) {
                try {
                    inFlightLock.wait(100);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private static final class Listener<T> {
        private final Class<T> type;
        private final Consumer<T> consumer;

        Listener(Class<T> type, Consumer<T> consumer) {
            this.type = type;
            this.consumer = consumer;
        }

        void accept(Object payload) {
            if (payload == null || type.isInstance(payload)) {
                consumer.accept(type.cast(payload));
            } else {
                LOG.debug("Dropping event payload of type {} for listener expecting {}", payload.getClass(), type);
            }
        }
    }
}
