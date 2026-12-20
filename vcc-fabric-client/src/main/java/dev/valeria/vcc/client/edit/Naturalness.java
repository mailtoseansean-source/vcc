package dev.valeria.vcc.client.edit;

import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What terrain work may touch: natural ground, natural plants and wild trees. Anything else (planks, bricks, glass,
 * torches, rails, crops, chests, hedges of placed leaves) marks a column as built, and terrain work leaves it alone.
 */
public final class Naturalness {
    private Naturalness() {}

    public static boolean naturalGround(BlockState s) {
        return Terraform.naturalTop(s) || s.is(BlockTags.BASE_STONE_OVERWORLD) || s.is(BlockTags.DIRT) || s.is(BlockTags.SAND)
                || s.is(BlockTags.TERRACOTTA) || s.is(BlockTags.COAL_ORES) || s.is(BlockTags.IRON_ORES) || s.is(BlockTags.COPPER_ORES)
                || s.is(BlockTags.GOLD_ORES) || s.is(BlockTags.REDSTONE_ORES) || s.is(BlockTags.LAPIS_ORES) || s.is(BlockTags.DIAMOND_ORES)
                || s.is(BlockTags.EMERALD_ORES) || s.is(Blocks.SANDSTONE) || s.is(Blocks.RED_SANDSTONE) || s.is(Blocks.CALCITE)
                || s.is(Blocks.DRIPSTONE_BLOCK) || s.is(Blocks.SMOOTH_BASALT) || s.is(Blocks.PACKED_ICE) || s.is(Blocks.ICE)
                || s.is(Blocks.BLUE_ICE) || s.is(Blocks.POWDER_SNOW) || s.is(Blocks.SNOW_BLOCK) || s.is(Blocks.MAGMA_BLOCK)
                || s.is(Blocks.OBSIDIAN) || s.is(Blocks.BEDROCK) || s.is(Blocks.AMETHYST_BLOCK) || s.is(Blocks.SCULK);
    }

    /** Wild tree parts: logs, and leaves that weren't placed by a player. */
    public static boolean wildTree(BlockState s) {
        if (s.is(BlockTags.LEAVES)) return !s.hasProperty(LeavesBlock.PERSISTENT) || !s.getValue(LeavesBlock.PERSISTENT);
        return s.is(BlockTags.LOGS);
    }

    /** Air, water and plants you walk through that grow on their own. */
    public static boolean naturalCover(BlockState s) {
        return s.isAir() || s.is(BlockTags.REPLACEABLE) || s.is(BlockTags.FLOWERS) || s.is(BlockTags.SAPLINGS)
                || s.is(Blocks.SUGAR_CANE) || s.is(Blocks.BAMBOO) || s.is(Blocks.SWEET_BERRY_BUSH) || s.is(Blocks.KELP)
                || s.is(Blocks.KELP_PLANT) || s.is(Blocks.MOSS_CARPET) || s.is(Blocks.BROWN_MUSHROOM) || s.is(Blocks.RED_MUSHROOM)
                || s.is(Blocks.CACTUS) || s.is(Blocks.PUMPKIN) || s.is(Blocks.MELON) || s.is(Blocks.LILY_PAD) || s.is(Blocks.SMALL_DRIPLEAF)
                || s.is(Blocks.BIG_DRIPLEAF) || s.is(Blocks.BIG_DRIPLEAF_STEM) || s.is(Blocks.COCOA) || s.is(Blocks.BEE_NEST);
    }
}
