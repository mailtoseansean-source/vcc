package dev.valeria.vcc.core.schematic;

import dev.valeria.vcc.core.edit.Pieces;
import dev.valeria.vcc.core.nbt.Nbt;
import dev.valeria.vcc.core.nbt.NbtCompound;
import dev.valeria.vcc.core.nbt.NbtList;

import java.util.HashMap;
import java.util.Map;

/** Writes part of a schematic as a vanilla structure NBT compound, which the game places with StructureTemplate. */
public final class StructureExport {
    private StructureExport() {}

    public static NbtCompound paletteEntry(String state) {
        NbtCompound e = new NbtCompound().putString("Name", Schematic.blockId(state));
        int i = state.indexOf('[');
        if (i >= 0 && state.endsWith("]")) {
            NbtCompound props = new NbtCompound();
            for (String kv : state.substring(i + 1, state.length() - 1).split(",")) {
                int eq = kv.indexOf('=');
                if (eq > 0) props.putString(kv.substring(0, eq), kv.substring(eq + 1));
            }
            if (!props.isEmpty()) e.put("Properties", props);
        }
        return e;
    }

    private static NbtList ints(int... v) {
        NbtList l = new NbtList(Nbt.INT);
        for (int x : v) l.add(x);
        return l;
    }

    /** @param includeAir true writes air too, so pasting clears what was there */
    public static NbtCompound piece(Schematic s, Pieces.Piece p, boolean includeAir) {
        Map<Long, NbtCompound> bes = new HashMap<>();
        for (Schematic.BlockEntity be : s.blockEntities()) bes.put(key(be.x(), be.y(), be.z()), be.data());
        Map<Integer, Integer> local = new HashMap<>();
        NbtList palette = new NbtList(Nbt.COMPOUND);
        NbtList blocks = new NbtList(Nbt.COMPOUND);
        for (int y = p.y(); y < p.y() + p.h(); y++)
            for (int z = p.z(); z < p.z() + p.l(); z++)
                for (int x = p.x(); x < p.x() + p.w(); x++) {
                    int pi = s.paletteIndexAt(x, y, z);
                    String state = s.palette().get(pi);
                    if (state.equals("minecraft:structure_void")) continue;
                    if (!includeAir && Schematic.isAir(state)) continue;
                    int li = local.computeIfAbsent(pi, k -> {
                        palette.add(paletteEntry(state));
                        return palette.size() - 1;
                    });
                    NbtCompound b = new NbtCompound().put("pos", ints(x - p.x(), y - p.y(), z - p.z())).putInt("state", li);
                    NbtCompound nbt = bes.get(key(x, y, z));
                    if (nbt != null) b.put("nbt", nbt.copy());
                    blocks.add(b);
                }
        NbtCompound out = new NbtCompound();
        // Without a DataVersion the game assumes a very old file; the caller adds the current one instead.
        if (s.dataVersion() > 0) out.putInt("DataVersion", s.dataVersion());
        return out
                .put("size", ints(p.w(), p.h(), p.l()))
                .put("palette", palette)
                .put("blocks", blocks)
                .put("entities", new NbtList(Nbt.COMPOUND));
    }

    private static long key(int x, int y, int z) {
        return ((long) x << 42) | ((long) y << 21) | z;
    }
}
