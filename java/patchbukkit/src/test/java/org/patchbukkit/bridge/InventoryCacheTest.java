package org.patchbukkit.bridge;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class InventoryCacheTest {

    private final UUID player = UUID.randomUUID();
    private final Object inventory = new Object();

    private void stored() {
        InventoryCache.store(player, inventory, 5, 1_000L, InventoryCache.stamp());
    }

    @Test
    void lastsForTheTickItWasReadIn() throws InterruptedException {
        assertFalse(InventoryCache.isFresh(player, inventory, 5, 1_000L));
        stored();
        assertTrue(InventoryCache.isFresh(player, inventory, 5, 2_000L));
        Thread reader = new Thread(() ->
            assertTrue(InventoryCache.isFresh(player, inventory, 5, 2_000L)));
        reader.start();
        reader.join();
        assertFalse(InventoryCache.isFresh(player, inventory, 6, 2_000L));
        assertFalse(InventoryCache.isFresh(player, inventory, 5, 1_000L + InventoryCache.MAX_AGE_NANOS));
        assertFalse(InventoryCache.isFresh(player, new Object(), 5, 2_000L));
    }

    @Test
    void droppedByWritesAndPerPlayer() {
        stored();
        InventoryCache.invalidate();
        assertFalse(InventoryCache.isFresh(player, inventory, 5, 2_000L));

        stored();
        InventoryCache.invalidate(UUID.randomUUID());
        assertTrue(InventoryCache.isFresh(player, inventory, 5, 2_000L));
        InventoryCache.invalidate(player);
        assertFalse(InventoryCache.isFresh(player, inventory, 5, 2_000L));
    }

    @Test
    void aWriteDuringTheReadDiscardsIt() {
        long stamp = InventoryCache.stamp();
        InventoryCache.invalidate();
        InventoryCache.store(player, inventory, 5, 1_000L, stamp);
        assertFalse(InventoryCache.isFresh(player, inventory, 5, 2_000L));
    }

    @Test
    void displayWritesKeepTheCaches() {
        for (String display : new String[] {"updateBossBar", "sendActionBar", "sendRawPacket",
                "setPlayerListHeaderFooter", "playerPlaySound"}) {
            stored();
            BridgeWrites.begin(display);
            BridgeWrites.end(display);
            assertTrue(InventoryCache.isFresh(player, inventory, 5, 2_000L), display);
            assertFalse(BridgeWrites.changesState(display), display);
        }
        assertTrue(BridgeWrites.changesState("setSneaking"));
        assertFalse(BridgeWrites.changesInventory("setSneaking"));
        for (String write : new String[] {"setPlayerInventorySlot", "setPlayerEquipment",
                "clearPlayerInventory", "playerSleep", "callEvent", "somethingNew"}) {
            stored();
            BridgeWrites.begin(write);
            assertFalse(InventoryCache.isFresh(player, inventory, 5, 2_000L), write);
        }
    }
}
