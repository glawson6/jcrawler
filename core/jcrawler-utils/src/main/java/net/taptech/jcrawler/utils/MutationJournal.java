package net.taptech.jcrawler.utils;

import java.util.AbstractList;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Records writes made through the tracked views it hands out, applying them to the real objects as they happen,
 * so that a losing attempt's writes can be undone afterwards: on the objects themselves ({@link #revert}) or on
 * a copy of them ({@link #undoOnto}).
 *
 * <p>Ported from {@code packages/utils/src/internals/mutation-journal.ts}. JavaScript proxies are replaced by
 * {@link Map}/{@link List} views over the real (JSON-shaped) collections: nested maps and lists reached through
 * a tracked view are tracked too; any other value is handed out as it is and its mutations are not recorded.
 * An undo on the live object only touches a property that still holds the value the attempt wrote; a value
 * written by someone else meanwhile is left alone and reported through the conflict handler.
 */
public final class MutationJournal {

    /** A recorded write. {@code key} is a String for maps and an Integer for lists. */
    public record Entry(Object target, List<Object> path, Object key, boolean had, Object prev, Object next, boolean deleted) {
    }

    /** Receives the key of a property that could not be reverted because someone else wrote it meanwhile. */
    @FunctionalInterface
    public interface ConflictHandler {
        void onConflict(Object key);
    }

    private final List<Entry> entries = new ArrayList<>();
    private final Map<Object, Object> views = new IdentityHashMap<>();
    private final Map<Object, List<Object>> paths = new IdentityHashMap<>();
    private boolean closed;

    /** Returns a tracked view of {@code target}; writes through the view are journaled and applied to it. */
    public Map<String, Object> track(Map<String, Object> target) {
        return trackMap(target, List.of());
    }

    public List<Object> track(List<Object> target) {
        return trackList(target, List.of());
    }

    public List<Entry> entries() {
        return List.copyOf(entries);
    }

    /** Stops recording. Views keep writing through. */
    public void close() {
        closed = true;
    }

    /** Keeps the writes: an alias of {@link #close()}. */
    public void keep() {
        close();
    }

    public void revert() {
        revert(null);
    }

    /** Undoes the recorded writes, newest first, and stops recording. */
    public void revert(ConflictHandler onConflict) {
        close();
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry entry = entries.get(i);
            // List removals are positional: an index always "exists" again once later elements shift, so they are
            // reinserted unconditionally. Map deletions and all writes are only undone when still untouched.
            boolean untouched;
            if (entry.deleted()) {
                untouched = entry.target() instanceof List || !has(entry.target(), entry.key());
            } else {
                untouched = same(get(entry.target(), entry.key()), entry.next());
            }
            if (!untouched) {
                if (onConflict != null) {
                    onConflict.onConflict(entry.key());
                }
                continue;
            }
            undo(entry.target(), entry, entry.prev());
        }
        entries.clear();
    }

    /**
     * Applies the inverse of the recorded writes onto {@code root}, a copy of the tracked object, and returns it.
     * The journal is left as it is. Restored values are deep-copied, so the copy shares nothing with the original.
     */
    public <T> T undoOnto(T root) {
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry entry = entries.get(i);
            Object target = root;
            for (Object step : entry.path()) {
                target = get(target, step);
                if (target == null) {
                    break;
                }
            }
            if (!(target instanceof Map) && !(target instanceof List)) {
                continue;
            }
            undo(target, entry, deepCopy(entry.prev()));
        }
        return root;
    }

    // --- views -------------------------------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private Map<String, Object> trackMap(Map<String, Object> target, List<Object> path) {
        Object cached = views.get(target);
        if (cached != null) {
            return (Map<String, Object>) cached;
        }
        paths.put(target, path);
        TrackedMap view = new TrackedMap(target, path);
        views.put(target, view);
        return view;
    }

    @SuppressWarnings("unchecked")
    private List<Object> trackList(List<Object> target, List<Object> path) {
        Object cached = views.get(target);
        if (cached != null) {
            return (List<Object>) cached;
        }
        paths.put(target, path);
        TrackedList view = new TrackedList(target, path);
        views.put(target, view);
        return view;
    }

    @SuppressWarnings("unchecked")
    private Object wrap(Object value, List<Object> path, Object key) {
        if (value instanceof Map<?, ?> map) {
            return trackMap((Map<String, Object>) map, append(path, key));
        }
        if (value instanceof List<?> list) {
            return trackList((List<Object>) list, append(path, key));
        }
        return value;
    }

    private void record(Object target, List<Object> path, Object key, boolean had, Object prev, Object next, boolean deleted) {
        if (!closed) {
            entries.add(new Entry(target, path, key, had, prev, next, deleted));
        }
    }

    private final class TrackedMap extends AbstractMap<String, Object> {
        private final Map<String, Object> target;
        private final List<Object> path;

        private TrackedMap(Map<String, Object> target, List<Object> path) {
            this.target = target;
            this.path = path;
        }

        @Override
        public Object get(Object key) {
            return wrap(target.get(key), path, key);
        }

        @Override
        public boolean containsKey(Object key) {
            return target.containsKey(key);
        }

        @Override
        public Object put(String key, Object value) {
            Object next = unwrap(value);
            boolean had = target.containsKey(key);
            Object prev = target.get(key);
            target.put(key, next);
            record(target, path, key, had, prev, next, false);
            return prev;
        }

        @Override
        public Object remove(Object key) {
            boolean had = target.containsKey(key);
            Object prev = target.get(key);
            target.remove(key);
            if (had) {
                record(target, path, key, true, prev, null, true);
            }
            return prev;
        }

        @Override
        public void clear() {
            for (String key : new ArrayList<>(target.keySet())) {
                remove(key);
            }
        }

        @Override
        public Set<Map.Entry<String, Object>> entrySet() {
            return new AbstractSet<>() {
                @Override
                public Iterator<Map.Entry<String, Object>> iterator() {
                    Iterator<Map.Entry<String, Object>> it = new ArrayList<>(target.entrySet()).iterator();
                    return new Iterator<>() {
                        private Map.Entry<String, Object> current;

                        @Override
                        public boolean hasNext() {
                            return it.hasNext();
                        }

                        @Override
                        public Map.Entry<String, Object> next() {
                            current = it.next();
                            String key = current.getKey();
                            return new SimpleEntry<>(key, wrap(current.getValue(), path, key)) {
                                @Override
                                public Object setValue(Object value) {
                                    return TrackedMap.this.put(key, value);
                                }
                            };
                        }

                        @Override
                        public void remove() {
                            TrackedMap.this.remove(current.getKey());
                        }
                    };
                }

                @Override
                public int size() {
                    return target.size();
                }
            };
        }
    }

    private final class TrackedList extends AbstractList<Object> {
        private final List<Object> target;
        private final List<Object> path;

        private TrackedList(List<Object> target, List<Object> path) {
            this.target = target;
            this.path = path;
        }

        @Override
        public Object get(int index) {
            return wrap(target.get(index), path, index);
        }

        @Override
        public int size() {
            return target.size();
        }

        @Override
        public Object set(int index, Object element) {
            Object next = unwrap(element);
            Object prev = target.set(index, next);
            record(target, path, index, true, prev, next, false);
            return prev;
        }

        @Override
        public void add(int index, Object element) {
            Object next = unwrap(element);
            target.add(index, next);
            record(target, path, index, false, null, next, false);
        }

        @Override
        public Object remove(int index) {
            Object prev = target.remove(index);
            record(target, path, index, true, prev, null, true);
            return prev;
        }

        @Override
        protected void removeRange(int fromIndex, int toIndex) {
            // Recorded from the highest index down, so the reverse replay reinserts them from the lowest up.
            for (int i = toIndex - 1; i >= fromIndex; i--) {
                remove(i);
            }
        }
    }

    // --- helpers -----------------------------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private Object unwrap(Object value) {
        if (value instanceof TrackedMap tracked) {
            return tracked.target;
        }
        if (value instanceof TrackedList tracked) {
            return tracked.target;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> real = (Map<String, Object>) map;
            for (Map.Entry<String, Object> entry : real.entrySet()) {
                Object inner = entry.getValue();
                Object unwrapped = unwrap(inner);
                if (unwrapped != inner) {
                    entry.setValue(unwrapped);
                }
            }
            return real;
        }
        if (value instanceof List<?> list) {
            List<Object> real = (List<Object>) list;
            for (int i = 0; i < real.size(); i++) {
                Object inner = real.get(i);
                Object unwrapped = unwrap(inner);
                if (unwrapped != inner) {
                    real.set(i, unwrapped);
                }
            }
            return real;
        }
        return value;
    }

    private static List<Object> append(List<Object> path, Object key) {
        List<Object> next = new ArrayList<>(path.size() + 1);
        next.addAll(path);
        next.add(key);
        return List.copyOf(next);
    }

    @SuppressWarnings("unchecked")
    private static boolean has(Object target, Object key) {
        if (target instanceof Map<?, ?> map) {
            return map.containsKey(key);
        }
        if (target instanceof List<?> list && key instanceof Integer index) {
            return index >= 0 && index < list.size();
        }
        return false;
    }

    private static Object get(Object target, Object key) {
        if (target instanceof Map<?, ?> map) {
            return map.get(key);
        }
        if (target instanceof List<?> list) {
            int index = key instanceof Integer i ? i : Integer.parseInt(String.valueOf(key));
            return index >= 0 && index < list.size() ? list.get(index) : null;
        }
        return null;
    }

    private static boolean same(Object a, Object b) {
        if (a instanceof Map || a instanceof List || b instanceof Map || b instanceof List) {
            return a == b;
        }
        return Objects.equals(a, b);
    }

    /**
     * Restores one entry on {@code target}. List elements are handled positionally: an added element is removed
     * and a removed one reinserted, shifting the rest, so the result stays something a sequence of adds and removes
     * could have produced, even next to elements another writer added meanwhile.
     */
    @SuppressWarnings("unchecked")
    private static void undo(Object target, Entry entry, Object value) {
        if (target instanceof List<?> rawList) {
            List<Object> list = (List<Object>) rawList;
            int index = entry.key() instanceof Integer i ? i : Integer.parseInt(String.valueOf(entry.key()));
            if (entry.deleted()) {
                list.add(Math.min(index, list.size()), value);
            } else if (entry.had()) {
                if (index < list.size()) {
                    list.set(index, value);
                }
            } else if (index < list.size()) {
                list.remove(index);
            }
            return;
        }
        if (target instanceof Map<?, ?> rawMap) {
            Map<String, Object> map = (Map<String, Object>) rawMap;
            String key = String.valueOf(entry.key());
            if (entry.had()) {
                map.put(key, value);
            } else {
                map.remove(key);
            }
        }
    }

    /** Deep-copies JSON-shaped values (maps and lists); other values are returned as they are. */
    @SuppressWarnings("unchecked")
    public static Object deepCopy(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                copy.put(String.valueOf(entry.getKey()), deepCopy(entry.getValue()));
            }
            return copy;
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object item : list) {
                copy.add(deepCopy(item));
            }
            return copy;
        }
        return value;
    }

    /** Convenience for tests and callers: applies {@code mutation} to a tracked view of {@code target}. */
    public void mutate(Map<String, Object> target, Consumer<Map<String, Object>> mutation) {
        mutation.accept(track(target));
    }
}
