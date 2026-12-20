package dev.valeria.vcc.client.tools;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.valeria.vcc.core.tools.ToolResult;
import dev.valeria.vcc.core.world.Box;
import dev.valeria.vcc.core.world.ChunkCoverage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Helpers shared by the tools. Methods that touch the world must run on the game thread. */
public final class ToolSupport {
    private ToolSupport() {}

    public static JsonObject schema(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    /** An error result when no world is loaded (title screen, loading screen). Game thread only. */
    public static Optional<ToolResult> requireWorld() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return Optional.of(ToolResult.error("Not in a world. Sean needs to open a world or join a server first."));
        return Optional.empty();
    }

    public static int intArg(JsonObject args, String name) {
        JsonElement e = args.get(name);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException(name + " is required and must be a whole number");
        double d = e.getAsDouble();
        if (d != Math.rint(d) || Math.abs(d) > 30_000_000) throw new IllegalArgumentException(name + " must be a whole number within the world border");
        return (int) d;
    }

    public static int intArg(JsonObject args, String name, int def, int min, int max) {
        if (!args.has(name) || args.get(name).isJsonNull()) return def;
        int v = intArg(args, name);
        if (v < min || v > max) throw new IllegalArgumentException(name + " must be between " + min + " and " + max);
        return v;
    }

    public static double doubleArg(JsonObject args, String name) {
        JsonElement e = args.get(name);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException(name + " is required and must be a number");
        double d = e.getAsDouble();
        if (Double.isNaN(d) || Double.isInfinite(d)) throw new IllegalArgumentException(name + " must be a finite number");
        return d;
    }

    public static boolean boolArg(JsonObject args, String name, boolean def) {
        JsonElement e = args.get(name);
        if (e == null || e.isJsonNull()) return def;
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isBoolean()) throw new IllegalArgumentException(name + " must be true or false");
        return e.getAsBoolean();
    }

    /** Chunks of the box that this client hasn't loaded. Game thread only. */
    public static List<int[]> missingChunks(ClientLevel level, Box box) {
        List<int[]> missing = new ArrayList<>();
        for (int[] c : ChunkCoverage.chunksOf(box)) if (!level.hasChunk(c[0], c[1])) missing.add(c);
        return missing;
    }

    /** Error when y is outside the dimension's build height. */
    public static Optional<ToolResult> checkHeight(ClientLevel level, int minY, int maxY) {
        int lo = level.getMinY();
        int hi = level.getMaxY();
        if (minY < lo || maxY > hi) return Optional.of(ToolResult.error("y must be between " + lo + " and " + hi + " in this dimension"));
        return Optional.empty();
    }

    public static String blockId(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
    }

    public static String dimension(ClientLevel level) {
        return level.dimension().identifier().toString();
    }

    public static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
