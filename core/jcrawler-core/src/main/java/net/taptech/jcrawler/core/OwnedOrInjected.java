package net.taptech.jcrawler.core;

import java.util.function.Supplier;

/**
 * Tracks whether a collaborator was created by the owner (and must be torn down by it) or injected.
 *
 * <p>Ported from packages/core/src/owned-or-injected.ts.
 */
public final class OwnedOrInjected<T> {

    private final T value;
    private final boolean owned;

    private OwnedOrInjected(T value, boolean owned) {
        this.value = value;
        this.owned = owned;
    }

    public static <T> OwnedOrInjected<T> injected(T value) {
        return new OwnedOrInjected<>(value, false);
    }

    public static <T> OwnedOrInjected<T> owned(T value) {
        return new OwnedOrInjected<>(value, true);
    }

    public static <T> OwnedOrInjected<T> resolve(T injected, Supplier<T> factory) {
        return injected != null ? injected(injected) : owned(factory.get());
    }

    public T get() {
        return value;
    }

    public boolean isOwned() {
        return owned;
    }
}
