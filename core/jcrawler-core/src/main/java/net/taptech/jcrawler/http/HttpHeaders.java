package net.taptech.jcrawler.http;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Case-insensitive, insertion-ordered HTTP header multimap. Not thread-safe.
 */
public final class HttpHeaders {

    private final Map<String, List<String>> values = new LinkedHashMap<>();
    private final Map<String, String> originalNames = new LinkedHashMap<>();

    public HttpHeaders() {
    }

    public static HttpHeaders of(Map<String, String> headers) {
        HttpHeaders h = new HttpHeaders();
        if (headers != null) {
            headers.forEach(h::set);
        }
        return h;
    }

    public static HttpHeaders ofMultimap(Map<String, List<String>> headers) {
        HttpHeaders h = new HttpHeaders();
        if (headers != null) {
            headers.forEach((k, v) -> {
                if (k != null) {
                    v.forEach(x -> h.add(k, x));
                }
            });
        }
        return h;
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    public Optional<String> first(String name) {
        List<String> v = values.get(key(name));
        return v == null || v.isEmpty() ? Optional.empty() : Optional.of(v.get(0));
    }

    public List<String> all(String name) {
        List<String> v = values.get(key(name));
        return v == null ? List.of() : Collections.unmodifiableList(v);
    }

    public boolean contains(String name) {
        return values.containsKey(key(name));
    }

    public HttpHeaders set(String name, String value) {
        String k = key(name);
        List<String> list = new ArrayList<>(1);
        list.add(value);
        values.put(k, list);
        originalNames.putIfAbsent(k, name);
        return this;
    }

    public HttpHeaders add(String name, String value) {
        String k = key(name);
        values.computeIfAbsent(k, x -> new ArrayList<>(1)).add(value);
        originalNames.putIfAbsent(k, name);
        return this;
    }

    public HttpHeaders setIfAbsent(String name, String value) {
        if (!contains(name)) {
            set(name, value);
        }
        return this;
    }

    public HttpHeaders remove(String name) {
        String k = key(name);
        values.remove(k);
        originalNames.remove(k);
        return this;
    }

    /** Lower-cased header names in insertion order. */
    public Set<String> names() {
        return Collections.unmodifiableSet(values.keySet());
    }

    /** First value per header, keyed by the originally supplied name. */
    public Map<String, String> toSingleValueMap() {
        Map<String, String> out = new LinkedHashMap<>();
        values.forEach((k, v) -> out.put(originalNames.getOrDefault(k, k), v.isEmpty() ? "" : v.get(0)));
        return out;
    }

    /** All values, keyed by lower-cased name. */
    public Map<String, List<String>> toMultimap() {
        Map<String, List<String>> out = new LinkedHashMap<>();
        values.forEach((k, v) -> out.put(k, List.copyOf(v)));
        return out;
    }

    public HttpHeaders copy() {
        HttpHeaders h = new HttpHeaders();
        values.forEach((k, v) -> v.forEach(x -> h.add(originalNames.getOrDefault(k, k), x)));
        return h;
    }

    public boolean isEmpty() {
        return values.isEmpty();
    }

    public int size() {
        return values.size();
    }

    @Override
    public String toString() {
        return toMultimap().toString();
    }
}
