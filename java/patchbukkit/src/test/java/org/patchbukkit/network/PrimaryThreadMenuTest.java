package org.patchbukkit.network;

import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.minecraft.server.level.ServerPlayer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.patchbukkit.bootstrap.HeadlessPaperServer;

import static org.junit.jupiter.api.Assertions.*;

/** Commands run on Pumpkin threads, not on the thread that booted the headless server. */
public class PrimaryThreadMenuTest {

    @TempDir
    static Path root;

    @BeforeAll
    public static void setUp() throws Exception {
        HeadlessPaperServer.boot(root);
    }

    @Test
    public void menuCanReplaceAnOpenMenuFromAPumpkinThread() throws Exception {
        UUID uuid = UUID.randomUUID();
        CompletableFuture<Void> result = new CompletableFuture<>();
        Thread thread = new Thread(() -> {
            try {
                assertFalse(HeadlessPaperServer.get().packetProcessor().isSameThread());
                Boolean previous = HeadlessPaperServer.enterPrimaryThread();
                try {
                    assertTrue(HeadlessPaperServer.get().packetProcessor().isSameThread());
                    ServerPlayer handle = VirtualChannelManager.getInstance().getOrCreateServerPlayer(uuid, "MenuUser");
                    Player player = handle.getBukkitEntity();
                    player.openInventory(Bukkit.createInventory(null, 9));
                    Inventory second = Bukkit.createInventory(null, 18);
                    player.openInventory(second);
                    assertSame(second, player.getOpenInventory().getTopInventory());
                } finally {
                    HeadlessPaperServer.restoreThreadState(previous);
                }
                result.complete(null);
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        }, "pumpkin-command");
        thread.start();
        try {
            result.get(30, TimeUnit.SECONDS);
        } finally {
            VirtualChannelManager.getInstance().removePlayer(uuid);
        }
    }
}
