package org.patchbukkit.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.bukkit.World;
import org.junit.jupiter.api.Test;

class PumpkinWorldNameTest {

    @Test
    void defaultDimensionsGetPaperNames() {
        assertEquals("lobby", PumpkinDedicatedServer.bukkitWorldName("lobby", World.Environment.NORMAL, "lobby"));
        assertEquals("lobby_nether", PumpkinDedicatedServer.bukkitWorldName("lobby", World.Environment.NETHER, "lobby"));
        assertEquals("lobby_the_end", PumpkinDedicatedServer.bukkitWorldName("lobby", World.Environment.THE_END, "lobby"));
        assertEquals("world_nether", PumpkinDedicatedServer.bukkitWorldName("", World.Environment.NETHER, null));
    }

    @Test
    void separateLevelsKeepTheirNames() {
        assertEquals("arena", PumpkinDedicatedServer.bukkitWorldName("arena", World.Environment.NORMAL, "lobby"));
        assertEquals("arena", PumpkinDedicatedServer.bukkitWorldName("arena", World.Environment.NETHER, "lobby"));
    }

    @Test
    void levelNameOptionIsPassedToPaper() {
        Path root = Path.of("build", "level-name-test");
        var options = HeadlessPaperServer.createOptions(root, root.resolve("plugins"), "lobby");
        assertTrue(options.has("level-name"));
        assertEquals("lobby", options.valueOf("level-name"));
        assertFalse(HeadlessPaperServer.createOptions(root, root.resolve("plugins"), null).has("level-name"));
    }

    @Test
    void pumpkinLevelsGetAShadowDimensionFolder() throws Exception {
        Path base = Files.createTempDirectory("pb-shadow-seed");
        Path lobby = Files.createDirectories(base.resolve("lobby"));
        Files.writeString(Files.createDirectories(lobby.resolve("world")).resolve("level.dat"), "practice");
        Files.writeString(Files.createDirectories(lobby.resolve("Arena")).resolve("level.dat"), "not a key");
        Files.createDirectories(lobby.resolve("dimensions"));
        Files.writeString(lobby.resolve("level.dat"), "lobby");
        Path universe = base.resolve("worlds");
        Path shadow = universe.resolve("lobby").resolve("dimensions").resolve("minecraft");

        assertEquals(List.of("world"), HeadlessPaperServer.seedShadowWorldFolders(lobby, universe, "lobby"));
        assertTrue(Files.isDirectory(shadow.resolve("world").resolve("region")));
        assertTrue(Files.isDirectory(shadow.resolve("world").resolve("data")));
        assertFalse(Files.exists(shadow.resolve("dimensions")));
        assertFalse(Files.exists(universe.resolve("world")));
        assertTrue(HeadlessPaperServer.seedShadowWorldFolders(lobby, universe, "lobby").isEmpty());
    }
}
