package org.patchbukkit.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class TickCacheTest {
    private final Object scope = new Object();

    @AfterEach
    void stop() {
        TickCache.end();
    }

    @Test
    void cachesNothingOutsideATick() {
        TickCache.put(scope, 1L, "stone");
        TickCache.markSynced(scope, "health");
        assertNull(TickCache.get(scope, 1L));
        assertFalse(TickCache.isSynced(scope, "health"));
    }

    @Test
    void remembersUntilAWriteHappens() throws InterruptedException {
        assertTrue(TickCache.begin());
        assertFalse(TickCache.begin());
        TickCache.put(scope, 1L, "stone");
        TickCache.markSynced(scope, "health");
        assertEquals("stone", TickCache.<String>get(scope, 1L));
        assertNull(TickCache.get(new Object(), 1L));
        assertTrue(TickCache.isSynced(scope, "health"));

        Thread writer = new Thread(TickCache::invalidate);
        writer.start();
        writer.join();

        assertNull(TickCache.get(scope, 1L));
        assertFalse(TickCache.isSynced(scope, "health"));
    }
}
