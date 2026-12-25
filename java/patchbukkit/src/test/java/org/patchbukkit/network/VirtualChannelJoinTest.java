package org.patchbukkit.network;

import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.server.level.ServerPlayer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.patchbukkit.bootstrap.HeadlessPaperServer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Player construction calls into Pumpkin, which releases the bridge's primary lock. A second thread
 * that takes that lock and registers the same player must not block on the first one.
 */
public class VirtualChannelJoinTest {

    @TempDir
    static Path root;

    @BeforeAll
    public static void setUp() throws Exception {
        HeadlessPaperServer.boot(root);
    }

    @Test
    public void registrationDoesNotBlockBehindAHostCall() throws Exception {
        VirtualChannelManager manager = VirtualChannelManager.getInstance();
        UUID uuid = UUID.randomUUID();
        CountDownLatch inHostCall = new CountDownLatch(1);
        CountDownLatch hostReturns = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        manager.constructionHook = id -> {
            if (!id.equals(uuid) || !first.getAndSet(false)) return;
            inHostCall.countDown();
            try {
                hostReturns.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }
        };
        try {
            CompletableFuture<ServerPlayer> slow = register(manager, uuid);
            assertTrue(inHostCall.await(10, TimeUnit.SECONDS));
            ServerPlayer fast = register(manager, uuid).get(20, TimeUnit.SECONDS);
            assertNotNull(fast);
            hostReturns.countDown();
            assertSame(fast, slow.get(20, TimeUnit.SECONDS));
            assertEquals(1, HeadlessPaperServer.get().getPlayerList().getPlayers().stream()
                .filter(p -> p.getUUID().equals(uuid)).count());
        } finally {
            hostReturns.countDown();
            manager.constructionHook = null;
            manager.removePlayer(uuid);
        }
    }

    private static CompletableFuture<ServerPlayer> register(VirtualChannelManager manager, UUID uuid) {
        CompletableFuture<ServerPlayer> result = new CompletableFuture<>();
        new Thread(() -> {
            Boolean previous = HeadlessPaperServer.enterPrimaryThread();
            try {
                result.complete(manager.getOrCreateServerPlayer(uuid, "Joiner", -1));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            } finally {
                HeadlessPaperServer.restoreThreadState(previous);
            }
        }, "pumpkin-join").start();
        return result;
    }
}
