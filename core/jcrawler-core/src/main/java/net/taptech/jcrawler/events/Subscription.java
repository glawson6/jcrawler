package net.taptech.jcrawler.events;

/** Handle returned by {@link EventManager#on}; closing it removes the listener. */
public interface Subscription extends AutoCloseable {
    @Override
    void close();
}
