package dev.valeria.vcc.client.edit;

import dev.valeria.vcc.core.terrain.HeightGrid;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/** Reads ground facts for a rectangle of columns from a loaded level (client or server). Run on that level's thread. */
public final class TerrainSampler {
    public static final class Sample {
        public final HeightGrid grid;
        /** Top ground block of each column (z * width + x), null when unknown. */
        public final BlockState[] surface;
        /** Highest non-air block of each column, trees and plants included. */
        public final int[] top;
        public final int unknownColumns;

        Sample(HeightGrid grid, BlockState[] surface, int[] top, int unknown) {
            this.grid = grid;
            this.surface = surface;
            this.top = top;
            this.unknownColumns = unknown;
        }

        public BlockState surfaceAt(int localX, int localZ) {
            return surface[localZ * grid.width() + localX];
        }

        public int topAt(int localX, int localZ) {
            return top[localZ * grid.width() + localX];
        }
    }

    private TerrainSampler() {}

    static boolean isTree(BlockState s) {
        return s.is(BlockTags.LEAVES) || s.is(BlockTags.LOGS);
    }

    /** Air, plants, snow layers and other things you walk through (but not water). */
    static boolean passable(BlockState s) {
        return !s.blocksMotion() && s.getFluidState().isEmpty();
    }

    public static Sample sample(Level level, int x0, int z0, int width, int length) {
        HeightGrid g = new HeightGrid(x0, z0, width, length);
        BlockState[] surface = new BlockState[width * length];
        int[] top = new int[width * length];
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int minY = level.getMinY();
        int unknown = 0;
        for (int lz = 0; lz < length; lz++)
            for (int lx = 0; lx < width; lx++) {
                int x = x0 + lx, z = z0 + lz;
                if (!level.hasChunk(x >> 4, z >> 4)) {
                    g.setUnknown(lx, lz);
                    unknown++;
                    continue;
                }
                int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
                top[lz * width + lx] = y;
                BlockState s = level.getBlockState(pos.set(x, y, z));
                boolean trees = false;
                while (y > minY && (isTree(s) || passable(s))) {
                    if (isTree(s)) trees = true;
                    s = level.getBlockState(pos.set(x, --y, z));
                }
                int water = 0;
                while (y > minY && s.getFluidState().is(FluidTags.WATER) && !s.blocksMotion()) {
                    water++;
                    s = level.getBlockState(pos.set(x, --y, z));
                    while (y > minY && passable(s)) s = level.getBlockState(pos.set(x, --y, z));
                }
                int voids = 0;
                for (int d = 1; d <= 8 && y - d > minY; d++) if (level.getBlockState(pos.set(x, y - d, z)).isAir()) voids++;
                g.set(lx, lz, y, water, trees, voids);
                surface[lz * width + lx] = s;
            }
        return new Sample(g, surface, top, unknown);
    }
}
