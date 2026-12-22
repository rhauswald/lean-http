package io.github.rhauswald.leanhttp;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiConsumer;

/**
 * Immutable HTTP headers. Names compare without regard to case; a name can have several values.
 */
public final class Headers {
    private static final Headers NONE = new Headers(new TreeMap<>(String.CASE_INSENSITIVE_ORDER));

    private final TreeMap<String, List<String>> valuesByName;

    private Headers(TreeMap<String, List<String>> valuesByName) {
        this.valuesByName = valuesByName;
    }

    public static Headers none() {
        return NONE;
    }

    public static Headers of(Map<String, ? extends List<String>> valuesByName) {
        TreeMap<String, List<String>> copy = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        valuesByName.forEach((name, values) -> {
            if (!values.isEmpty()) {
                copy.computeIfAbsent(name, ignored -> new ArrayList<>()).addAll(values);
            }
        });
        copy.replaceAll((name, values) -> List.copyOf(values));
        return new Headers(copy);
    }

    public Optional<String> first(String name) {
        return all(name).stream().findFirst();
    }

    public List<String> all(String name) {
        return valuesByName.getOrDefault(name, List.of());
    }

    public boolean contains(String name) {
        return valuesByName.containsKey(name);
    }

    public Set<String> names() {
        return Collections.unmodifiableSet(valuesByName.keySet());
    }

    public boolean isEmpty() {
        return valuesByName.isEmpty();
    }

    public void forEach(BiConsumer<String, List<String>> action) {
        valuesByName.forEach(action);
    }

    /** These headers plus one more value for {@code name}. */
    public Headers adding(String name, String value) {
        TreeMap<String, List<String>> copy = new TreeMap<>(valuesByName);
        List<String> values = new ArrayList<>(copy.getOrDefault(name, List.of()));
        values.add(value);
        copy.put(name, List.copyOf(values));
        return new Headers(copy);
    }

    /** These headers with {@code value} as the only value for {@code name}. */
    public Headers replacing(String name, String value) {
        TreeMap<String, List<String>> copy = new TreeMap<>(valuesByName);
        copy.remove(name);
        copy.put(name, List.of(value));
        return new Headers(copy);
    }

    /** These headers, plus every header of {@code fallback} whose name is not set here. */
    public Headers withFallback(Headers fallback) {
        TreeMap<String, List<String>> copy = new TreeMap<>(valuesByName);
        fallback.valuesByName.forEach(copy::putIfAbsent);
        return new Headers(copy);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Headers headers && valuesByName.equals(headers.valuesByName);
    }

    @Override
    public int hashCode() {
        return valuesByName.hashCode();
    }

    @Override
    public String toString() {
        return valuesByName.toString();
    }
}
