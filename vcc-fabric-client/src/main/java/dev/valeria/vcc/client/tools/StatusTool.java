package dev.valeria.vcc.client.tools;

import com.google.gson.JsonObject;
import dev.valeria.vcc.client.VccContext;
import dev.valeria.vcc.core.tools.ToolDefinition;
import dev.valeria.vcc.core.tools.ToolHandler;
import dev.valeria.vcc.core.tools.ToolResult;
import net.minecraft.client.Minecraft;

public final class StatusTool {
    private StatusTool() {}

    public static ToolDefinition definition() {
        return new ToolDefinition("vcc_status",
                "Connection and game state: mod version, whether a world is open, singleplayer or multiplayer, dimension, game mode, "
                        + "render distance, build height, emergency stop and auto mode (no Allow/Deny prompts). Call this first.",
                ToolSupport.schema("{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}"), true, false);
    }

    public static ToolHandler handler(VccContext ctx) {
        return args -> ctx.main.call(() -> {
            Minecraft mc = Minecraft.getInstance();
            JsonObject o = new JsonObject();
            o.addProperty("mod", "vcc-fabric-client " + ctx.version);
            o.addProperty("minecraft", "1.21.11");
            o.addProperty("port", ctx.port);
            o.addProperty("emergencyStop", ctx.safety.stopped());
            o.addProperty("autoMode", ctx.autoApproved());
            boolean inWorld = mc.level != null && mc.player != null;
            o.addProperty("inWorld", inWorld);
            if (inWorld) {
                o.addProperty("mode", mc.isLocalServer() ? "singleplayer" : "multiplayer");
                o.addProperty("player", mc.player.getName().getString());
                o.addProperty("dimension", ToolSupport.dimension(mc.level));
                o.addProperty("gameMode", mc.gameMode == null ? "unknown" : mc.gameMode.getPlayerMode().getName());
                o.addProperty("renderDistanceChunks", mc.options.renderDistance().get());
                o.addProperty("minY", mc.level.getMinY());
                o.addProperty("maxY", mc.level.getMaxY());
                o.addProperty("paused", mc.isPaused());
                o.addProperty("screen", mc.screen == null ? "none" : mc.screen.getClass().getSimpleName());
            } else {
                o.addProperty("screen", mc.screen == null ? "none" : mc.screen.getClass().getSimpleName());
            }
            return ToolResult.text(o.toString());
        });
    }
}
