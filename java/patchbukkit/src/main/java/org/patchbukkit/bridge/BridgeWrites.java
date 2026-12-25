package org.patchbukkit.bridge;

import java.util.Set;

/**
 * Decides which caches a bridge request outdates. The generated FFI wrappers call this around
 * every request that is not a plain read. Unknown names count as changing everything.
 */
public final class BridgeWrites {
    /** Requests that only change what clients see or hear, never anything the bridge reads back. */
    private static final Set<String> DISPLAY_ONLY = Set.of(
        "broadcastMessage", "playWorldSound", "playerEntityPlaySound", "playerPlaySound",
        "registerCommand", "registerEvent", "resetTitle", "setCompassTarget",
        "setPlayerListHeaderFooter", "setPlayerListName", "setServerMotd", "spawnParticle",
        "stopSound", "updateBossBar");

    /** Requests that change server state but cannot change what is in an inventory. */
    private static final Set<String> NOT_INVENTORY = Set.of(
        "addPotionEffect", "clearPotionEffects", "modifyEntityAttributeModifier",
        "modifyScoreboardTag", "removePotionEffect", "resetPlayerTime", "resetPlayerWeather",
        "setAbilities", "setBlockData", "setChunkForceLoaded", "setDisplayName",
        "setEntityAbsorption", "setEntityAttributeBase", "setEntityMetadata", "setEntityPose",
        "setEntityVelocity", "setExhaustion", "setExperience", "setFoodLevel",
        "setPlayerTime", "setPlayerWeather", "setRespawnPoint", "setSaturation",
        "setServerTickRate", "setSneaking", "setSpectatorTarget", "setSprinting",
        "setWorldBorder", "setWorldTime", "setWorldWeather", "swingEntityHand");

    private BridgeWrites() {}

    static boolean changesState(String method) {
        // Anything "send..." is a packet or message on its way to a client.
        return !method.startsWith("send") && !DISPLAY_ONLY.contains(method);
    }

    static boolean changesInventory(String method) {
        return changesState(method) && !NOT_INVENTORY.contains(method);
    }

    /** Before the request is made. */
    public static void begin(String method) {
        if (changesState(method)) TickCache.invalidate();
        if (changesInventory(method)) InventoryCache.invalidate();
    }

    /** After it returns, so a read another thread made meanwhile is not kept. */
    public static void end(String method) {
        if (changesInventory(method)) InventoryCache.invalidate();
    }
}
