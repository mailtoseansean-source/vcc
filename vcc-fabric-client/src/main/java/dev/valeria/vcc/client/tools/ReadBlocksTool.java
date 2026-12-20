package dev.valeria.vcc.client.tools;

import com.google.gson.JsonObject;
import dev.valeria.vcc.client.VccContext;
import dev.valeria.vcc.core.tools.ToolDefinition;
import dev.valeria.vcc.core.tools.ToolHandler;
import dev.valeria.vcc.core.tools.ToolResult;
import dev.valeria.vcc.core.world.Box;
import dev.valeria.vcc.core.world.ChunkCoverage;
import dev.valeria.vcc.core.world.PaletteEncoder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;
import java.util.Optional;

public final class ReadBlocksTool {
    public static final long MAX_VOLUME = 32_768;

    private ReadBlocksTool() {}

    public static ToolDefinition definition() {
        return new ToolDefinition("read_blocks",
                "Block states in a box (corners inclusive, any order), at most 32768 blocks (e.g. 32x32x32). Returns a palette of "
                        + "full block states and one palette index per block, looping y outermost, then z, then x. Fails, naming the "
                        + "chunks, if any part of the box isn't loaded on Sean's client; unloaded blocks are never reported as air.",
                ToolSupport.schema("""
                        {"type":"object","properties":{
                          "x1":{"type":"integer"},"y1":{"type":"integer"},"z1":{"type":"integer"},
                          "x2":{"type":"integer"},"y2":{"type":"integer"},"z2":{"type":"integer"}},
                         "required":["x1","y1","z1","x2","y2","z2"],"additionalProperties":false}"""), true, false);
    }

    public static ToolHandler handler(VccContext ctx) {
        return args -> {
            Box box = Box.of(ToolSupport.intArg(args, "x1"), ToolSupport.intArg(args, "y1"), ToolSupport.intArg(args, "z1"),
                    ToolSupport.intArg(args, "x2"), ToolSupport.intArg(args, "y2"), ToolSupport.intArg(args, "z2"));
            box.requireVolumeAtMost(MAX_VOLUME);
            return ctx.main.call(() -> {
                Optional<ToolResult> noWorld = ToolSupport.requireWorld();
                if (noWorld.isPresent()) return noWorld.get();
                ClientLevel level = Minecraft.getInstance().level;
                Optional<ToolResult> badY = ToolSupport.checkHeight(level, box.minY(), box.maxY());
                if (badY.isPresent()) return badY.get();
                List<int[]> missing = ToolSupport.missingChunks(level, box);
                if (!missing.isEmpty()) return ToolResult.error(ChunkCoverage.describeMissing(missing));
                PaletteEncoder enc = new PaletteEncoder();
                BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
                int nonAir = 0;
                for (int y = box.minY(); y <= box.maxY(); y++)
                    for (int z = box.minZ(); z <= box.maxZ(); z++)
                        for (int x = box.minX(); x <= box.maxX(); x++) {
                            BlockState s = level.getBlockState(pos.set(x, y, z));
                            if (!s.isAir()) nonAir++;
                            enc.add(BlockStateParser.serialize(s));
                        }
                JsonObject o = enc.toJson(box);
                o.addProperty("dimension", ToolSupport.dimension(level));
                o.addProperty("nonAir", nonAir);
                return ToolResult.text(o.toString());
            });
        };
    }
}
