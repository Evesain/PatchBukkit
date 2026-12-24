package org.patchbukkit.network;

import io.netty.channel.ChannelInboundHandlerAdapter;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.patchbukkit.bootstrap.HeadlessPaperServer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A plugin closing a player's virtual channel, and packet upcalls racing it, must never wedge the
 * Pumpkin thread that fired the packet event.
 */
public class VirtualChannelDisconnectTest {

    @TempDir
    static Path root;

    @BeforeAll
    public static void setUp() throws Exception {
        HeadlessPaperServer.boot(root);
    }

    private static PatchBukkitVirtualChannel channelWithPacketPlugin(UUID uuid) {
        PatchBukkitVirtualChannel channel = VirtualChannelManager.getInstance().getOrCreateChannel(uuid);
        channel.pipeline().addBefore("packet_handler", "test-packet-plugin", new ChannelInboundHandlerAdapter());
        assertTrue(channel.hasCustomPipelineHandlers());
        return channel;
    }

    @Test
    public void upcallFailsOpenWhileChannelIsHeld() throws Exception {
        UUID uuid = UUID.randomUUID();
        PatchBukkitVirtualChannel channel = channelWithPacketPlugin(uuid);
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = new Thread(() -> {
            channel.tryLockPipeline(1000);
            held.countDown();
            try {
                release.await();
            } catch (InterruptedException ignored) {
            } finally {
                channel.unlockPipeline();
            }
        }, "stalled-plugin");
        holder.start();
        try {
            assertTrue(held.await(5, TimeUnit.SECONDS));
            long start = System.nanoTime();
            int result = VirtualChannelManager.handlePacketUpcall(
                uuid.getMostSignificantBits(), uuid.getLeastSignificantBits(), 0x10, 0L, 0, 1);
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertEquals(0, result, "a held channel lets the packet through instead of taking it");
            assertTrue(elapsedMs < VirtualChannelManager.UPCALL_LOCK_TIMEOUT_MS + 2000,
                "upcall waited " + elapsedMs + " ms");
        } finally {
            release.countDown();
            holder.join(5000);
            VirtualChannelManager.getInstance().removePlayer(uuid);
        }
    }

    @Test
    public void upcallShortCircuitsAfterPluginClosedChannel() {
        UUID uuid = UUID.randomUUID();
        PatchBukkitVirtualChannel channel = channelWithPacketPlugin(uuid);
        channel.close();
        assertFalse(channel.isActive());
        assertEquals(0, VirtualChannelManager.handlePacketUpcall(
            uuid.getMostSignificantBits(), uuid.getLeastSignificantBits(), 0x10, 0L, 0, 1));
        assertEquals(0, VirtualChannelManager.handlePacketUpcall(
            uuid.getMostSignificantBits(), uuid.getLeastSignificantBits(), 0x10, 0L, 0, 0));
        assertSame(channel, VirtualChannelManager.getInstance().getOrCreateChannel(uuid),
            "upcalls must not replace the closed channel");
        VirtualChannelManager.getInstance().removePlayer(uuid);
    }

    @Test
    public void kickReasonComesFromPluginDisconnectPacket() {
        UUID uuid = UUID.randomUUID();
        PatchBukkitVirtualChannel channel = VirtualChannelManager.getInstance().getOrCreateChannel(uuid);
        assertEquals("Disconnected", VirtualChannelManager.disconnectReason(uuid, channel));
        channel.writeAndFlush(new net.minecraft.network.protocol.common.ClientboundDisconnectPacket(
            net.minecraft.network.chat.Component.literal("Invalid packet")));
        assertEquals("Invalid packet", VirtualChannelManager.disconnectReason(uuid, channel));
        VirtualChannelManager.getInstance().removePlayer(uuid);
    }

    @Test
    public void primaryRegistrationFromForeignThreadAddsPlayerToLevel() throws Exception {
        UUID uuid = UUID.randomUUID();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread jniThread = new Thread(() -> {
            try {
                VirtualChannelManager.registerPlayer(uuid.toString(), "ForeignJoin", false, 5151, true);
            } catch (Throwable t) {
                failure.set(t);
            }
        }, "Thread-pumpkin-export");
        jniThread.start();
        jniThread.join(30_000);
        assertNull(failure.get());
        try {
            org.bukkit.entity.Player player = Bukkit.getPlayer(uuid);
            assertNotNull(player, "registered player must be online");
            ServerPlayer sp = ((CraftPlayer) player).getHandle();
            assertTrue(sp.level() instanceof ServerLevel);
            assertSame(sp, ((ServerLevel) sp.level()).getEntity(uuid),
                "the player must be in its level's entity lookup (main-thread check passed)");
        } finally {
            VirtualChannelManager.getInstance().removePlayer(uuid);
        }
    }
}
