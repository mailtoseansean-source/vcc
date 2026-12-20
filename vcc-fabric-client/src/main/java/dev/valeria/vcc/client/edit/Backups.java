package dev.valeria.vcc.client.edit;

import dev.valeria.vcc.core.edit.Pieces;
import dev.valeria.vcc.core.world.Box;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Saves a box as vanilla structure pieces (air included) before an edit, and puts them back for undo. */
public final class Backups {
    public static final int PIECE = 32;

    private Backups() {}

    /** One step per piece; each writes {@code dir/p<i>.nbt}. The piece list goes to {@code dir/pieces.txt}. */
    public static List<EditJob.Step> captureSteps(Box box, Path dir) throws IOException {
        Files.createDirectories(dir);
        List<Pieces.Piece> pieces = Pieces.split(box.sizeX(), box.sizeY(), box.sizeZ(), PIECE);
        StringBuilder index = new StringBuilder();
        List<EditJob.Step> steps = new ArrayList<>();
        for (int i = 0; i < pieces.size(); i++) {
            Pieces.Piece p = pieces.get(i);
            int wx = box.minX() + p.x(), wy = box.minY() + p.y(), wz = box.minZ() + p.z();
            index.append(i).append(' ').append(wx).append(' ').append(wy).append(' ').append(wz).append('\n');
            Path file = dir.resolve("p" + i + ".nbt");
            steps.add(new EditJob.Step("backup", p.volume(), level -> {
                StructureTemplate t = new StructureTemplate();
                t.fillFromWorld(level, new BlockPos(wx, wy, wz), new Vec3i(p.w(), p.h(), p.l()), false, List.of());
                NbtIo.writeCompressed(t.save(new CompoundTag()), file);
            }));
        }
        Files.writeString(dir.resolve("pieces.txt"), index.toString(), StandardCharsets.UTF_8);
        return steps;
    }

    public static List<EditJob.Step> restoreSteps(Path dir) throws IOException {
        Path index = dir.resolve("pieces.txt");
        if (!Files.isRegularFile(index)) throw new IOException("No backup found in " + dir);
        List<EditJob.Step> steps = new ArrayList<>();
        for (String line : Files.readAllLines(index, StandardCharsets.UTF_8)) {
            String[] f = line.trim().split(" ");
            if (f.length != 4) continue;
            Path file = dir.resolve("p" + f[0] + ".nbt");
            BlockPos pos = new BlockPos(Integer.parseInt(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3]));
            steps.add(new EditJob.Step("restore", PIECE * PIECE * PIECE, level -> {
                if (!Files.isRegularFile(file)) return; // a cancelled backup never wrote this piece: nothing was changed there
                CompoundTag tag = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
                StructureTemplate t = level.getServer().getStructureManager().readStructure(tag);
                t.placeInWorld(level, pos, pos, new StructurePlaceSettings().setIgnoreEntities(true).setLiquidSettings(LiquidSettings.IGNORE_WATERLOGGING),
                        RandomSource.create(), Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS);
            }));
        }
        return steps;
    }
}
