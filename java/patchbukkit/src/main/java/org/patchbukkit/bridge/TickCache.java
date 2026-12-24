package org.patchbukkit.bridge;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Remembers what has already been read from Pumpkin during the current scheduler tick.
 *
 * <p>Every host call costs two thread hand-offs, so asking again for a value that cannot have
 * changed through the bridge is expensive. The cache only exists on the thread running the tick,
 * and any write through the bridge, from any thread, drops everything.
 */
public final class TickCache {
    private static final ThreadLocal<TickCache> ACTIVE = new ThreadLocal<>();
    private static final AtomicLong WRITES = new AtomicLong();

    private final HashMap<Key, Object> values = new HashMap<>();
    private final HashSet<Key> synced = new HashSet<>();
    private long seenWrites = WRITES.get();

    private record Key(Object scope, Object id) {
        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && key.scope == scope && Objects.equals(key.id, id);
        }

        @Override
        public int hashCode() {
            return 31 * System.identityHashCode(scope) + Objects.hashCode(id);
        }
    }

    private TickCache() {}

    /** Starts caching on this thread. Returns false if it was already caching. */
    public static boolean begin() {
        if (ACTIVE.get() != null) return false;
        ACTIVE.set(new TickCache());
        return true;
    }

    public static void end() {
        ACTIVE.remove();
    }

    /** Call for every bridge request that may change server state. */
    public static void invalidate() {
        WRITES.incrementAndGet();
    }

    /** The value stored this tick under the given scope (compared by identity) and id, or null. */
    @SuppressWarnings("unchecked")
    public static <T> T get(Object scope, Object id) {
        TickCache cache = current();
        return cache == null ? null : (T) cache.values.get(new Key(scope, id));
    }

    public static void put(Object scope, Object id, Object value) {
        TickCache cache = current();
        if (cache != null) cache.values.put(new Key(scope, id), value);
    }

    /** Whether {@link #markSynced} was called for this pair this tick. */
    public static boolean isSynced(Object scope, Object id) {
        TickCache cache = current();
        return cache != null && cache.synced.contains(new Key(scope, id));
    }

    public static void markSynced(Object scope, Object id) {
        TickCache cache = current();
        if (cache != null) cache.synced.add(new Key(scope, id));
    }

    private static TickCache current() {
        TickCache cache = ACTIVE.get();
        if (cache == null) return null;
        long writes = WRITES.get();
        if (writes != cache.seenWrites) {
            cache.values.clear();
            cache.synced.clear();
            cache.seenWrites = writes;
        }
        return cache;
    }
}
