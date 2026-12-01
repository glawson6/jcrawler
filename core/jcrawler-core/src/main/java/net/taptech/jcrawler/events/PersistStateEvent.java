package net.taptech.jcrawler.events;

/** Payload of {@link EventType#PERSIST_STATE}. */
public record PersistStateEvent(boolean isMigrating) {
}
