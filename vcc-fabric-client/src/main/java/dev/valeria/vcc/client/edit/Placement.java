package dev.valeria.vcc.client.edit;

import dev.valeria.vcc.core.edit.Pieces;
import dev.valeria.vcc.core.edit.Rotations;
import dev.valeria.vcc.core.schematic.Schematic;
import dev.valeria.vcc.core.schematic.StructureExport;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Pastes a schematic through vanilla structure templates, one 32-block piece per step. */
public final class Placement {
    private Placement() {}

    public static Rotation rotation(int degrees) {
        return switch (((degrees % 360) + 360) % 360) {
            case 90 -> Rotation.CLOCKWISE_90;
            case 180 -> Rotation.CLOCKWISE_180;
            case 270 -> Rotation.COUNTERCLOCKWISE_90;
            default -> Rotation.NONE;
        };
    }

    /** Block ids the game doesn't know. Old names may still be upgraded by the game's data fixers. */
    public static Set<String> unknownIds(Schematic s) {
        Set<String> out = new TreeSet<>();
        for (String state : s.palette()) {
            String id = Schematic.blockId(state);
            Identifier rl = Identifier.tryParse(id);
            if (rl == null || BuiltInRegistries.BLOCK.get(rl).isEmpty()) out.add(id);
        }
        return out;
    }

    /**
     * @param minX    world x where the rotated build's west edge goes
     * @param minZ    world z where the rotated build's north edge goes
     * @param bottomY world y of the schematic's layer 0
     */
    public static List<EditJob.Step> pasteSteps(Schematic s, int minX, int bottomY, int minZ, int rot, boolean includeAir) {
        int[] origin = Rotations.placeOrigin(minX, minZ, s.sizeX(), s.sizeZ(), rot);
        Rotation r = rotation(rot);
        List<EditJob.Step> steps = new ArrayList<>();
        for (Pieces.Piece p : Pieces.split(s.sizeX(), s.sizeY(), s.sizeZ(), 32)) {
            int[] off = Rotations.rotate(p.x(), p.z(), rot);
            BlockPos pos = new BlockPos(origin[0] + off[0], bottomY + p.y(), origin[1] + off[1]);
            steps.add(new EditJob.Step("paste", p.volume(), level -> {
                CompoundTag tag = McNbt.toMinecraft(StructureExport.piece(s, p, includeAir));
                if (!tag.contains("DataVersion")) NbtUtils.addCurrentDataVersion(tag);
                StructureTemplate t = level.getServer().getStructureManager().readStructure(tag);
                StructurePlaceSettings settings = new StructurePlaceSettings().setRotation(r).setIgnoreEntities(true);
                t.placeInWorld(level, pos, pos, settings, RandomSource.create(), Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS);
            }));
        }
        return steps;
    }
}
