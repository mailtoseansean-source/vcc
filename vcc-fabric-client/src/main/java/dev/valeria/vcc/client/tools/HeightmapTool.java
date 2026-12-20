package dev.valeria.vcc.client.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.valeria.vcc.client.VccContext;
import dev.valeria.vcc.core.tools.ToolDefinition;
import dev.valeria.vcc.core.tools.ToolHandler;
import dev.valeria.vcc.core.tools.ToolResult;
import dev.valeria.vcc.core.world.Box;
import dev.valeria.vcc.core.world.ChunkCoverage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class HeightmapTool {
    public static final int MAX_SIDE = 256;
    public static final int AUTO_MAX_COLUMNS = 4096;

    private HeightmapTool() {}

    public static ToolDefinition definition() {
        return new ToolDefinition("get_heightmap",
                "Ground surface over an x/z area (corners inclusive, at most 256 per side). For each sampled column: "
                        + "[groundY, surfaceBlockIndex, waterDepth]. groundY is the top solid block, skipping air, plants, leaves and "
                        + "logs; waterDepth counts water blocks above it. Columns go z outer, x inner. step samples every Nth block "
                        + "(1-16); when left out it is chosen so at most 4096 columns come back. Fails, naming the chunks, if any "
                        + "part isn't loaded.",
                ToolSupport.schema("""
                        {"type":"object","properties":{
                          "x1":{"type":"integer"},"z1":{"type":"integer"},"x2":{"type":"integer"},"z2":{"type":"integer"},
                          "step":{"type":"integer","minimum":1,"maximum":16}},
                         "required":["x1","z1","x2","z2"],"additionalProperties":false}"""), true, false);
    }

    /** Smallest step that keeps the sample count at or under the limit. */
    static int autoStep(int sizeX, int sizeZ) {
        for (int s = 1; s <= 16; s++) {
            long cols = (long) ((sizeX + s - 1) / s) * ((sizeZ + s - 1) / s);
            if (cols <= AUTO_MAX_COLUMNS) return s;
        }
        return 16;
    }

    private static boolean skippable(BlockState s) {
        return s.is(BlockTags.LEAVES) || s.is(BlockTags.LOGS) || (!s.blocksMotion() && s.getFluidState().isEmpty());
    }

    public static ToolHandler handler(VccContext ctx) {
        return args -> {
            int x1 = ToolSupport.intArg(args, "x1"), z1 = ToolSupport.intArg(args, "z1");
            int x2 = ToolSupport.intArg(args, "x2"), z2 = ToolSupport.intArg(args, "z2");
            Box area = Box.of(x1, 0, z1, x2, 0, z2);
            if (area.sizeX() > MAX_SIDE || area.sizeZ() > MAX_SIDE)
                return ToolResult.error("Area is " + area.sizeX() + "x" + area.sizeZ() + "; each side can be at most " + MAX_SIDE + ". Split it.");
            int step = args.has("step") ? ToolSupport.intArg(args, "step", 1, 1, 16) : autoStep(area.sizeX(), area.sizeZ());
            return ctx.main.call(() -> {
                Optional<ToolResult> noWorld = ToolSupport.requireWorld();
                if (noWorld.isPresent()) return noWorld.get();
                ClientLevel level = Minecraft.getInstance().level;
                List<int[]> missing = ToolSupport.missingChunks(level, area);
                if (!missing.isEmpty()) return ToolResult.error(ChunkCoverage.describeMissing(missing));
                Map<String, Integer> palette = new LinkedHashMap<>();
                JsonArray cols = new JsonArray();
                BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
                int minY = level.getMinY();
                int lowest = Integer.MAX_VALUE, highest = Integer.MIN_VALUE, wet = 0;
                for (int z = area.minZ(); z <= area.maxZ(); z += step) {
                    for (int x = area.minX(); x <= area.maxX(); x += step) {
                        int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
                        BlockState s = level.getBlockState(pos.set(x, y, z));
                        while (y > minY && skippable(s)) s = level.getBlockState(pos.set(x, --y, z));
                        int water = 0;
                        while (y > minY && s.getFluidState().is(FluidTags.WATER) && !s.blocksMotion()) {
                            water++;
                            s = level.getBlockState(pos.set(x, --y, z));
                            while (y > minY && (s.is(BlockTags.LEAVES) || (!s.blocksMotion() && s.getFluidState().isEmpty())))
                                s = level.getBlockState(pos.set(x, --y, z));
                        }
                        String id = ToolSupport.blockId(s);
                        int idx = palette.computeIfAbsent(id, k -> palette.size());
                        JsonArray c = new JsonArray();
                        c.add(y);
                        c.add(idx);
                        c.add(water);
                        cols.add(c);
                        lowest = Math.min(lowest, y);
                        highest = Math.max(highest, y);
                        if (water > 0) wet++;
                    }
                }
                JsonObject o = new JsonObject();
                JsonArray a = new JsonArray();
                for (int v : new int[]{area.minX(), area.minZ(), area.maxX(), area.maxZ()}) a.add(v);
                o.add("area", a);
                o.addProperty("step", step);
                o.addProperty("columnsX", (area.sizeX() + step - 1) / step);
                o.addProperty("columnsZ", (area.sizeZ() + step - 1) / step);
                o.addProperty("order", "z outer, x inner; each column [groundY, surfaceBlockIndex, waterDepth]");
                JsonArray pal = new JsonArray();
                palette.keySet().forEach(pal::add);
                o.add("palette", pal);
                o.add("columns", cols);
                o.addProperty("lowestGround", lowest);
                o.addProperty("highestGround", highest);
                o.addProperty("columnsUnderWater", wet);
                return ToolResult.text(o.toString());
            });
        };
    }
}
