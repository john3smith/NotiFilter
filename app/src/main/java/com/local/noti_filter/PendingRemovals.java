package com.local.noti_filter;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.ToLongFunction;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Shared by posted events and background scans of existing notifications. */
final class PendingRemovals<T> {
    private final LinkedHashMap<String, T> entries = new LinkedHashMap<>();
    private final int capacity;
    private final long maxAge;
    private final ToLongFunction<T> requestedAt;

    PendingRemovals(int capacity, long maxAge, ToLongFunction<T> requestedAt) {
        this.capacity = capacity;
        this.maxAge = maxAge;
        this.requestedAt = requestedAt;
    }

    boolean offer(String key, Supplier<T> factory, long now) {
        return offer(key, factory, now, item -> false);
    }

    synchronized boolean offer(String key, Supplier<T> factory, long now, Predicate<T> samePost) {
        Iterator<Map.Entry<String, T>> iterator = entries.entrySet().iterator();
        while (iterator.hasNext()) {
            T oldest = iterator.next().getValue();
            if (now - requestedAt.applyAsLong(oldest) <= maxAge) break;
            iterator.remove();
        }
        T previous = entries.get(key);
        if (previous != null && samePost.test(previous)) return false;
        if (previous == null && entries.size() >= capacity) return false;
        T value = factory.get();
        // A refreshed key must move to the tail, preserving timestamp ordering.
        entries.remove(key);
        entries.put(key, value);
        return true;
    }

    synchronized T remove(String key) { return entries.remove(key); }
    synchronized void clear() { entries.clear(); }
}
