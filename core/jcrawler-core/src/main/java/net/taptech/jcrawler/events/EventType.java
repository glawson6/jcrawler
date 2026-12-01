package net.taptech.jcrawler.events;

/**
 * Events emitted by the {@link EventManager}.
 *
 * <p>Ported from packages/core/src/events/event-manager.ts ({@code EventType}).
 */
public enum EventType {
    PERSIST_STATE("persistState"),
    SYSTEM_INFO("systemInfo"),
    MIGRATING("migrating"),
    ABORTING("aborting"),
    EXIT("exit"),
    STATUS_MESSAGE("statusMessage");

    private final String value;

    EventType(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }
}
