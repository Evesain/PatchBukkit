package org.patchbukkit.network;

import java.io.File;
import java.nio.file.Path;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.patchbukkit.bootstrap.HeadlessPaperServer;

import static org.junit.jupiter.api.Assertions.*;

/** packetevents must decode a virtual connection with the server's protocol, never UNKNOWN. */
public class PacketEventsClientVersionTest {

    @TempDir
    static Path root;

    @BeforeAll
    public static void setUp() throws Exception {
        HeadlessPaperServer.boot(root);
    }

    @Test
    public void virtualPlayerGetsCurrentClientVersion() throws Exception {
        File jar = new File("build/test-plugins/packetevents-spigot-2.15.1.jar");
        Plugin plugin = Bukkit.getPluginManager().loadPlugin(jar);
        assertNotNull(plugin);
        Bukkit.getPluginManager().enablePlugin(plugin);
        UUID uuid = UUID.randomUUID();
        VirtualChannelManager.registerPlayer(uuid.toString(), "VersionJoin", false, 5252, true);
        try {
            org.bukkit.entity.Player player = Bukkit.getPlayer(uuid);
            ClassLoader loader = plugin.getClass().getClassLoader();
            var apiType = Class.forName("com.github.retrooper.packetevents.PacketEventsAPI", true, loader);
            Object api = Class.forName("com.github.retrooper.packetevents.PacketEvents", true, loader)
                .getMethod("getAPI").invoke(null);
            Object playerManager = apiType.getMethod("getPlayerManager").invoke(api);
            var managerType = Class.forName("com.github.retrooper.packetevents.manager.player.PlayerManager", true, loader);
            Object user = managerType.getMethod("getUser", Object.class).invoke(playerManager, player);
            assertNotNull(user, "packetevents has no user for the player");
            Class<?> userType = Class.forName("com.github.retrooper.packetevents.protocol.player.User", true, loader);
            Object version = userType.getMethod("getClientVersion").invoke(user);
            Object state = userType.getMethod("getDecoderState").invoke(user);
            System.out.println("PE user version=" + version + " decoderState=" + state + " encoderState=" + userType.getMethod("getEncoderState").invoke(user));
            PatchBukkitVirtualChannel ch = VirtualChannelManager.getInstance().getOrCreateChannel(uuid);
            System.out.println("PIPELINE " + ch.pipeline().names());
            ch.writeAndFlush(new net.minecraft.network.protocol.game.ClientboundPlayerAbilitiesPacket(((org.bukkit.craftbukkit.entity.CraftPlayer) player).getHandle().getAbilities()));
            byte[] abilities = {66, 0, 0x3d, 0x4c, (byte) 0xcc, (byte) 0xcd, 0x3d, (byte) 0xcc, (byte) 0xcc, (byte) 0xcd};
            var arena = java.lang.foreign.Arena.ofConfined();
            var segment = arena.allocateFrom(java.lang.foreign.ValueLayout.JAVA_BYTE, abilities);
            VirtualChannelManager.handlePacketUpcall(uuid.getMostSignificantBits(), uuid.getLeastSignificantBits(), 66, segment.address(), abilities.length - 1, 0);
            System.out.println("ACTIVE " + ch.isActive());
            assertEquals("V_26_4", String.valueOf(version));
            assertEquals("PLAY", String.valueOf(state));
            assertEquals("PLAY", String.valueOf(userType.getMethod("getEncoderState").invoke(user)),
                "outbound packets must be decoded as PLAY packets");
            assertTrue(ch.isActive(), "packetevents must not have kicked the player");
        } finally {
            VirtualChannelManager.getInstance().removePlayer(uuid);
        }
    }
}
