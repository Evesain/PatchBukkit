package org.patchbukkit.bridge;

import java.lang.ref.WeakReference;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Remembers which player inventories already mirror Pumpkin's, so that repeated reads within one
 * tick, on any thread, do not copy the whole inventory across the host boundary again.
 *
 * <p>An entry lasts until the tick ends (and never longer than {@link #MAX_AGE_NANOS}, in case the
 * heartbeat stalls), until a bridge write that can change an inventory, or until Pumpkin reports an
 * event, which is how changes made by the client arrive.
 */
public final class InventoryCache {
    static final long MAX_AGE_NANOS = 50_000_000L;

    private static final AtomicLong WRITES = new AtomicLong();
    private static final ConcurrentHashMap<UUID, Entry> ENTRIES = new ConcurrentHashMap<>();

    private record Entry(WeakReference<Object> inventory, int tick, long nanos, long writes) {}

    private InventoryCache() {}

    /** Take this before reading from the host, and hand it to {@link #store} afterwards. */
    public static long stamp() {
        return WRITES.get();
    }

    /** Whether {@code inventory} still holds what Pumpkin would answer. */
    public static boolean isFresh(UUID player, Object inventory, int tick, long nanos) {
        Entry entry = ENTRIES.get(player);
        return entry != null
            && entry.tick == tick
            && entry.writes == WRITES.get()
            && nanos - entry.nanos < MAX_AGE_NANOS
            && entry.inventory.get() == inventory;
    }

    /** Call once the host's answer has been copied into {@code inventory}. */
    public static void store(UUID player, Object inventory, int tick, long nanos, long stamp) {
        ENTRIES.put(player, new Entry(new WeakReference<>(inventory), tick, nanos, stamp));
    }

    /** Drops every inventory. */
    public static void invalidate() {
        WRITES.incrementAndGet();
    }

    /** Drops one player's inventory. */
    public static void invalidate(UUID player) {
        ENTRIES.remove(player);
    }
}
