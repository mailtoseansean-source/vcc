package dev.valeria.vcc.client.edit;

import dev.valeria.vcc.core.terrain.BlendPlanner;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns a blend plan into block changes: clears trees and plants over the build, raises ground with the column's own
 * surface block on top and dirt (or sand) under it, cuts ground down and re-tops it. Under the build itself an optional
 * foundation block replaces the earth fill.
 */
public final class Terraform {
    /** No neighbour updates, and no container spills: the backup holds the contents. */
    static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS;
    private static final int COLUMNS_PER_STEP = 256;

    private Terraform() {}

    static boolean naturalTop(BlockState s) {
        return s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.DIRT) || s.is(Blocks.COARSE_DIRT) || s.is(Blocks.PODZOL) || s.is(Blocks.MYCELIUM)
                || s.is(Blocks.SAND) || s.is(Blocks.RED_SAND) || s.is(Blocks.GRAVEL) || s.is(Blocks.SNOW_BLOCK) || s.is(Blocks.STONE)
                || s.is(Blocks.MUD) || s.is(Blocks.CLAY) || s.is(Blocks.ROOTED_DIRT) || s.is(Blocks.MOSS_BLOCK) || s.is(Blocks.TERRACOTTA)
                || s.is(Blocks.ANDESITE) || s.is(Blocks.DIORITE) || s.is(Blocks.GRANITE) || s.is(Blocks.DEEPSLATE) || s.is(Blocks.TUFF);
    }

    /** What goes under the surface block: dirt under grassy tops, sand under sand, the same block otherwise. */
    static BlockState under(BlockState top) {
        if (top.is(Blocks.SAND)) return Blocks.SAND.defaultBlockState();
        if (top.is(Blocks.RED_SAND)) return Blocks.RED_SAND.defaultBlockState();
        if (top.is(Blocks.GRAVEL)) return Blocks.GRAVEL.defaultBlockState();
        if (top.is(Blocks.STONE) || top.is(Blocks.ANDESITE) || top.is(Blocks.DIORITE) || top.is(Blocks.GRANITE)
                || top.is(Blocks.DEEPSLATE) || top.is(Blocks.TUFF) || top.is(Blocks.TERRACOTTA)) return top;
        return Blocks.DIRT.defaultBlockState();
    }

    /**
     * @param inFootprint world (x, z) -> true for columns under the build
     * @param foundation  block to raise the ground with under the build, or null for earth
     * @param clearMargin columns within this many blocks of the build lose trees and plants
     */
    public static List<EditJob.Step> steps(TerrainSampler.Sample sample, BlendPlanner.Plan plan, java.util.function.BiPredicate<Integer, Integer> inFootprint,
                                           java.util.function.BiPredicate<Integer, Integer> nearFootprint, BlockState foundation) {
        var g = sample.grid;
        Map<Long, Integer> targets = new HashMap<>();
        for (BlendPlanner.Change c : plan.changes()) targets.put(key(c.x(), c.z()), c.to());
        List<int[]> columns = new ArrayList<>(); // x, z, from, to, clearTrees
        for (int lz = 0; lz < g.length(); lz++)
            for (int lx = 0; lx < g.width(); lx++) {
                if (!g.known(lx, lz)) continue;
                int x = g.originX() + lx, z = g.originZ() + lz;
                Integer to = targets.get(key(x, z));
                boolean clear = nearFootprint.test(x, z) && sample.topAt(lx, lz) > g.ground(lx, lz);
                if (to == null && !clear) continue;
                columns.add(new int[]{x, z, g.ground(lx, lz), to == null ? g.ground(lx, lz) : to, clear ? 1 : 0, lx, lz});
            }
        List<EditJob.Step> steps = new ArrayList<>();
        for (int start = 0; start < columns.size(); start += COLUMNS_PER_STEP) {
            List<int[]> batch = columns.subList(start, Math.min(columns.size(), start + COLUMNS_PER_STEP));
            long weight = 0;
            for (int[] c : batch) weight += Math.abs(c[3] - c[2]) + 2;
            steps.add(new EditJob.Step("terrain", weight, level -> {
                BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
                for (int[] c : batch) {
                    int x = c[0], z = c[1], from = c[2], to = c[3], lx = c[5], lz = c[6];
                    int[] range = dev.valeria.vcc.core.terrain.ColumnRange.touched(from, to, sample.topAt(lx, lz), c[4] == 1);
                    if (range == null || !natural(level, pos, x, z, range)) continue; // something built here since sampling
                    BlockState surface = sample.surfaceAt(lx, lz);
                    if (surface == null || !naturalTop(surface)) surface = Blocks.GRASS_BLOCK.defaultBlockState();
                    BlockState sub = under(surface);
                    boolean under = inFootprint.test(x, z);
                    if (c[4] == 1) {
                        for (int y = sample.topAt(lx, lz); y > from; y--) {
                            BlockState s = level.getBlockState(pos.set(x, y, z));
                            if (TerrainSampler.isTree(s) || TerrainSampler.passable(s)) level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
                        }
                    }
                    if (to > from) {
                        level.setBlock(pos.set(x, from, z), sub, FLAGS); // the old top is buried now
                        for (int y = from + 1; y <= to; y++) {
                            BlockState b;
                            if (under && foundation != null) b = foundation;
                            else if (y == to) b = surface;
                            else b = to - y <= 3 ? sub : Blocks.STONE.defaultBlockState();
                            level.setBlock(pos.set(x, y, z), b, FLAGS);
                        }
                    } else if (to < from) {
                        int top = Math.max(from, sample.topAt(lx, lz));
                        for (int y = top; y > to; y--) {
                            BlockState s = level.getBlockState(pos.set(x, y, z));
                            if (y <= from || TerrainSampler.isTree(s) || TerrainSampler.passable(s)) level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
                        }
                        level.setBlock(pos.set(x, to, z), under && foundation != null ? foundation : surface, FLAGS);
                    }
                }
            }));
        }
        return steps;
    }

    /** True when every block in the range is natural ground, natural cover or a wild tree, with no block entity. */
    static boolean natural(net.minecraft.server.level.ServerLevel level, BlockPos.MutableBlockPos pos, int x, int z, int[] range) {
        for (int y = range[0]; y <= range[1]; y++) {
            BlockState s = level.getBlockState(pos.set(x, y, z));
            if (level.getBlockEntity(pos) != null) return false;
            if (!(Naturalness.naturalGround(s) || Naturalness.naturalCover(s) || Naturalness.wildTree(s))) return false;
        }
        return true;
    }

    /** Lowest and highest y the plan can touch across all its columns, as {low, high}, or null. */
    public static int[] touchedY(TerrainSampler.Sample sample, BlendPlanner.Plan plan, java.util.function.BiPredicate<Integer, Integer> nearFootprint,
                                 int[] xzBounds) {
        var g = sample.grid;
        Map<Long, Integer> targets = new HashMap<>();
        for (BlendPlanner.Change c : plan.changes()) targets.put(key(c.x(), c.z()), c.to());
        int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
        for (int lz = 0; lz < g.length(); lz++)
            for (int lx = 0; lx < g.width(); lx++) {
                if (!g.known(lx, lz)) continue;
                int x = g.originX() + lx, z = g.originZ() + lz;
                Integer to = targets.get(key(x, z));
                int from = g.ground(lx, lz);
                int[] r = dev.valeria.vcc.core.terrain.ColumnRange.touched(from, to == null ? from : to, sample.topAt(lx, lz), nearFootprint.test(x, z));
                if (r == null) continue;
                low = Math.min(low, r[0]);
                high = Math.max(high, r[1]);
                xzBounds[0] = Math.min(xzBounds[0], x);
                xzBounds[1] = Math.min(xzBounds[1], z);
                xzBounds[2] = Math.max(xzBounds[2], x);
                xzBounds[3] = Math.max(xzBounds[3], z);
            }
        return low == Integer.MAX_VALUE ? null : new int[]{low, high};
    }

    static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xffffffffL);
    }
}
