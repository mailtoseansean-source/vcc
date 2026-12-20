package dev.valeria.vcc.core.schematic;

import dev.valeria.vcc.core.nbt.Nbt;
import dev.valeria.vcc.core.nbt.NbtCompound;
import dev.valeria.vcc.core.nbt.NbtList;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/** Reads Litematica (.litematic), Sponge v1-v3 (.schem) and vanilla structure (.nbt) files. */
public final class SchematicReaders {
    private SchematicReaders() {}

    public static Schematic read(String fileName, InputStream in) throws IOException {
        NbtCompound root;
        try {
            root = Nbt.read(in).tag();
        } catch (IOException | RuntimeException e) {
            throw new IOException(fileName + " isn't a schematic this mod can read (" + e.getMessage() + ")");
        }
        String name = fileName.replaceAll("\\.[^.]+$", "");
        try {
            if (root.contains("Regions")) return litematic(name, root);
            if (root.get("Schematic") instanceof NbtCompound s) return sponge(name, s);
            if (root.contains("BlockData") || root.get("Blocks") instanceof NbtCompound) return sponge(name, root);
            if (root.contains("blocks") && (root.contains("palette") || root.contains("palettes"))) return structure(name, root);
        } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
            throw new IOException(fileName + " is damaged: " + e.getMessage());
        }
        if (root.get("Blocks") instanceof byte[]) throw new IOException(fileName + " is an old MCEdit .schematic (numeric ids). Re-save it as .schem or .litematic.");
        throw new IOException(fileName + ": unknown schematic format");
    }

    static String stateOf(NbtCompound entry) {
        Map<String, String> props = new LinkedHashMap<>();
        NbtCompound p = entry.getCompound("Properties");
        for (String k : p.keys()) props.put(k, String.valueOf(p.get(k)));
        return Schematic.format(entry.getString("Name"), props);
    }

    // ---------------------------------------------------------------- Sponge
    private static Schematic sponge(String name, NbtCompound sch) {
        int version = sch.contains("Version") ? sch.getInt("Version") : 1;
        int w = sch.getShort("Width") & 0xFFFF, h = sch.getShort("Height") & 0xFFFF, l = sch.getShort("Length") & 0xFFFF;
        NbtCompound palette;
        byte[] data;
        NbtList bes;
        if (version >= 3) {
            NbtCompound blocks = sch.getCompound("Blocks");
            palette = blocks.getCompound("Palette");
            data = blocks.getByteArray("Data");
            bes = blocks.getList("BlockEntities");
        } else {
            palette = sch.getCompound("Palette");
            data = sch.getByteArray("BlockData");
            bes = version == 2 ? sch.getList("BlockEntities") : sch.getList("TileEntities");
        }
        Schematic.Builder b = new Schematic.Builder(name, w, h, l).dataVersion(sch.getInt("DataVersion"));
        Map<Integer, Integer> remap = new java.util.HashMap<>();
        for (String state : palette.keys()) remap.put(palette.getInt(state), b.paletteId(Schematic.canonical(state)));
        int count = w * h * l;
        int pos = 0;
        for (int i = 0; i < count; i++) {
            int value = 0, shift = 0;
            while (true) {
                if (pos >= data.length) throw new IllegalArgumentException("block data ends early at block " + i);
                int byt = data[pos++] & 0xFF;
                value |= (byt & 0x7F) << shift;
                if ((byt & 0x80) == 0) break;
                shift += 7;
                if (shift > 28) throw new IllegalArgumentException("bad varint");
            }
            Integer id = remap.get(value);
            if (id == null) throw new IllegalArgumentException("palette index " + value + " missing");
            int y = i / (w * l), rem = i % (w * l), z = rem / w, x = rem % w;
            b.set(x, y, z, id);
        }
        for (int i = 0; i < bes.size(); i++) {
            NbtCompound be = bes.compound(i);
            int[] p = be.getIntArray("Pos");
            if (p.length != 3) continue;
            NbtCompound d = version >= 3 ? be.getCompound("Data").copy() : be.copy();
            d.remove("Pos");
            d.remove("Id");
            d.putString("id", be.getString("Id"));
            b.blockEntity(p[0], p[1], p[2], d);
        }
        return b.entityCount(sch.getList("Entities").size()).build();
    }

    // ---------------------------------------------------------------- Litematica
    private record Region(NbtCompound tag, int minX, int minY, int minZ, int sx, int sy, int sz) {}

    private static int corner(int pos, int size) {
        return size < 0 ? pos + size + 1 : pos;
    }

    private static Schematic litematic(String name, NbtCompound root) {
        NbtCompound regions = root.getCompound("Regions");
        java.util.List<Region> list = new java.util.ArrayList<>();
        int mnx = Integer.MAX_VALUE, mny = Integer.MAX_VALUE, mnz = Integer.MAX_VALUE;
        int mxx = Integer.MIN_VALUE, mxy = Integer.MIN_VALUE, mxz = Integer.MIN_VALUE;
        for (String key : regions.keys()) {
            NbtCompound r = regions.getCompound(key);
            NbtCompound pos = r.getCompound("Position"), size = r.getCompound("Size");
            int sx = size.getInt("x"), sy = size.getInt("y"), sz = size.getInt("z");
            if (sx == 0 || sy == 0 || sz == 0) continue;
            Region reg = new Region(r, corner(pos.getInt("x"), sx), corner(pos.getInt("y"), sy), corner(pos.getInt("z"), sz),
                    Math.abs(sx), Math.abs(sy), Math.abs(sz));
            list.add(reg);
            mnx = Math.min(mnx, reg.minX);
            mny = Math.min(mny, reg.minY);
            mnz = Math.min(mnz, reg.minZ);
            mxx = Math.max(mxx, reg.minX + reg.sx - 1);
            mxy = Math.max(mxy, reg.minY + reg.sy - 1);
            mxz = Math.max(mxz, reg.minZ + reg.sz - 1);
        }
        if (list.isEmpty()) throw new IllegalArgumentException("no regions");
        Schematic.Builder b = new Schematic.Builder(name, mxx - mnx + 1, mxy - mny + 1, mxz - mnz + 1)
                .dataVersion(root.getInt("MinecraftDataVersion"));
        int entities = 0;
        for (Region r : list) {
            NbtList pal = r.tag.getList("BlockStatePalette");
            int[] ids = new int[pal.size()];
            for (int i = 0; i < pal.size(); i++) ids[i] = b.paletteId(stateOf(pal.compound(i)));
            long[] packed = r.tag.getLongArray("BlockStates");
            int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(Math.max(1, pal.size() - 1)));
            long mask = (1L << bits) - 1;
            int layer = r.sx * r.sz;
            for (int y = 0; y < r.sy; y++)
                for (int z = 0; z < r.sz; z++)
                    for (int x = 0; x < r.sx; x++) {
                        long index = (long) y * layer + (long) z * r.sx + x;
                        long start = index * bits;
                        int startArr = (int) (start >> 6);
                        int endArr = (int) (((index + 1) * bits - 1) >> 6);
                        int startBit = (int) (start & 63);
                        long v;
                        if (startArr == endArr) v = (packed[startArr] >>> startBit) & mask;
                        else v = ((packed[startArr] >>> startBit) | (packed[endArr] << (64 - startBit))) & mask;
                        if (v >= ids.length) throw new IllegalArgumentException("palette index " + v + " missing");
                        int id = ids[(int) v];
                        if (id != 0) b.set(r.minX - mnx + x, r.minY - mny + y, r.minZ - mnz + z, id);
                    }
            NbtList tes = r.tag.getList("TileEntities");
            for (int i = 0; i < tes.size(); i++) {
                NbtCompound te = tes.compound(i).copy();
                int x = te.getInt("x"), y = te.getInt("y"), z = te.getInt("z");
                te.remove("x");
                te.remove("y");
                te.remove("z");
                b.blockEntity(r.minX - mnx + x, r.minY - mny + y, r.minZ - mnz + z, te);
            }
            entities += r.tag.getList("Entities").size();
        }
        return b.entityCount(entities).build();
    }

    // ---------------------------------------------------------------- vanilla structure
    private static Schematic structure(String name, NbtCompound root) {
        NbtList size = root.getList("size");
        Schematic.Builder b = new Schematic.Builder(name, ((Number) size.get(0)).intValue(), ((Number) size.get(1)).intValue(),
                ((Number) size.get(2)).intValue()).dataVersion(root.getInt("DataVersion"));
        NbtList palette = root.contains("palette") ? root.getList("palette") : ((NbtList) root.getList("palettes").get(0));
        int[] ids = new int[palette.size()];
        for (int i = 0; i < palette.size(); i++) ids[i] = b.paletteId(stateOf(palette.compound(i)));
        NbtList blocks = root.getList("blocks");
        for (int i = 0; i < blocks.size(); i++) {
            NbtCompound blk = blocks.compound(i);
            NbtList p = blk.getList("pos");
            int x = ((Number) p.get(0)).intValue(), y = ((Number) p.get(1)).intValue(), z = ((Number) p.get(2)).intValue();
            b.set(x, y, z, ids[blk.getInt("state")]);
            if (blk.get("nbt") instanceof NbtCompound nbt) b.blockEntity(x, y, z, nbt.copy());
        }
        return b.entityCount(root.getList("entities").size()).build();
    }
}
