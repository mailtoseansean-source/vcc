package dev.valeria.vcc.client.edit;

import dev.valeria.vcc.core.edit.Journal;
import dev.valeria.vcc.core.tools.ToolResult;
import dev.valeria.vcc.core.world.Box;
import dev.valeria.vcc.core.world.ChunkCoverage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The single-player world Claude may edit: the integrated server, the player's level and the world's journal. */
public final class WorldAccess {
    public record Target(IntegratedServer server, ServerLevel level, Journal journal) {}

    private static final Map<Path, Journal> JOURNALS = new HashMap<>();

    private WorldAccess() {}

    /** Game thread only. Throws with a message Claude can relay when editing isn't allowed here. */
    public static Target resolve() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) throw new IllegalStateException("Not in a world. Sean needs to open his test world first.");
        IntegratedServer server = mc.getSingleplayerServer();
        if (server == null) {
            throw new IllegalStateException("World editing works in single player for now. On a server, use run_command; the server version of these tools comes later.");
        }
        ServerPlayer sp = server.getPlayerList().getPlayer(mc.player.getUUID());
        if (sp == null || !sp.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)) {
            throw new IllegalStateException("This world has cheats off, so the mod won't edit it. Sean can open it to LAN with cheats on, or use a world with cheats allowed.");
        }
        ServerLevel level = server.getLevel(mc.level.dimension());
        if (level == null) throw new IllegalStateException("Couldn't find the server side of this dimension.");
        Path dir = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().resolve("vcc-backups");
        Journal journal;
        synchronized (JOURNALS) {
            journal = JOURNALS.computeIfAbsent(dir, Journal::load);
        }
        return new Target(server, level, journal);
    }

    /** Error naming chunks of the box the server doesn't have loaded, or null. Server thread only. */
    public static String missingChunks(ServerLevel level, Box box) {
        List<int[]> missing = new ArrayList<>();
        for (int[] c : ChunkCoverage.chunksOf(box)) if (!level.hasChunk(c[0], c[1])) missing.add(c);
        return missing.isEmpty() ? null : ChunkCoverage.describeMissing(missing).replace("on this client", "in the world right now");
    }

    public static ToolResult heightError(ServerLevel level, Box box) {
        if (box.minY() < level.getMinY() || box.maxY() > level.getMaxY())
            return ToolResult.error("y must stay between " + level.getMinY() + " and " + level.getMaxY() + " here; the edit spans " + box.minY() + ".." + box.maxY());
        return null;
    }
}
