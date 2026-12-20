package dev.valeria.vcc.core.schematic;

import dev.valeria.vcc.core.nbt.NbtCompound;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** A build loaded from any schematic format: a box of block states (canonical strings) plus block entity data. */
public final class Schematic {
    /** Block entity data at a position inside the schematic; data holds "id" and no position keys. */
    public record BlockEntity(int x, int y, int z, NbtCompound data) {}

    private final String name;
    private final int sizeX, sizeY, sizeZ;
    private final List<String> palette;
    private final int[] indices;
    private final List<BlockEntity> blockEntities;
    private final int entityCount;
    private final int dataVersion;

    private Schematic(Builder b) {
        this.name = b.name;
        this.sizeX = b.sizeX;
        this.sizeY = b.sizeY;
        this.sizeZ = b.sizeZ;
        this.palette = List.copyOf(b.palette);
        this.indices = b.indices;
        this.blockEntities = List.copyOf(b.blockEntities);
        this.entityCount = b.entityCount;
        this.dataVersion = b.dataVersion;
    }

    public String name() { return name; }
    public int sizeX() { return sizeX; }
    public int sizeY() { return sizeY; }
    public int sizeZ() { return sizeZ; }
    public long volume() { return (long) sizeX * sizeY * sizeZ; }
    public List<String> palette() { return palette; }
    public List<BlockEntity> blockEntities() { return blockEntities; }
    public int entityCount() { return entityCount; }
    /** 0 when the file doesn't say (Sponge v1). */
    public int dataVersion() { return dataVersion; }

    int index(int x, int y, int z) {
        return (y * sizeZ + z) * sizeX + x;
    }

    public int paletteIndexAt(int x, int y, int z) {
        return indices[index(x, y, z)];
    }

    public String stateAt(int x, int y, int z) {
        return palette.get(indices[index(x, y, z)]);
    }

    public static boolean isAir(String state) {
        return state.equals("minecraft:air") || state.equals("minecraft:cave_air") || state.equals("minecraft:void_air");
    }

    /** Block id without properties. */
    public static String blockId(String state) {
        int i = state.indexOf('[');
        return i < 0 ? state : state.substring(0, i);
    }

    /** Value of one property, or null. */
    public static String property(String state, String key) {
        int i = state.indexOf('[');
        if (i < 0) return null;
        for (String kv : state.substring(i + 1, state.length() - 1).split(",")) {
            int eq = kv.indexOf('=');
            if (eq > 0 && kv.substring(0, eq).trim().equals(key)) return kv.substring(eq + 1).trim();
        }
        return null;
    }

    /** "oak_door[half=lower,facing=north]" becomes "minecraft:oak_door[facing=north,half=lower]". */
    public static String canonical(String state) {
        String s = state.trim();
        String id = s;
        Map<String, String> props = new TreeMap<>();
        int i = s.indexOf('[');
        if (i >= 0) {
            id = s.substring(0, i);
            String inner = s.substring(i + 1, s.endsWith("]") ? s.length() - 1 : s.length());
            for (String kv : inner.split(",")) {
                int eq = kv.indexOf('=');
                if (eq > 0) props.put(kv.substring(0, eq).trim(), kv.substring(eq + 1).trim());
            }
        }
        return format(id, props);
    }

    public static String format(String id, Map<String, String> props) {
        String full = id.contains(":") ? id : "minecraft:" + id;
        if (props.isEmpty()) return full;
        StringBuilder b = new StringBuilder(full).append('[');
        boolean first = true;
        for (Map.Entry<String, String> e : new TreeMap<>(props).entrySet()) {
            if (!first) b.append(',');
            b.append(e.getKey()).append('=').append(e.getValue());
            first = false;
        }
        return b.append(']').toString();
    }

    /** Count of each block id (properties ignored), air excluded. */
    public Map<String, Integer> blockCounts() {
        int[] perPalette = new int[palette.size()];
        for (int v : indices) perPalette[v]++;
        Map<String, Integer> out = new TreeMap<>();
        for (int p = 0; p < palette.size(); p++) {
            if (perPalette[p] == 0 || isAir(palette.get(p))) continue;
            out.merge(blockId(palette.get(p)), perPalette[p], Integer::sum);
        }
        return out;
    }

    public static final class Builder {
        private final String name;
        private final int sizeX, sizeY, sizeZ;
        private final List<String> palette = new ArrayList<>();
        private final Map<String, Integer> lookup = new HashMap<>();
        private final int[] indices;
        private final List<BlockEntity> blockEntities = new ArrayList<>();
        private int entityCount;
        private int dataVersion;

        public Builder(String name, int sizeX, int sizeY, int sizeZ) {
            if (sizeX <= 0 || sizeY <= 0 || sizeZ <= 0) throw new IllegalArgumentException("Empty schematic size " + sizeX + "x" + sizeY + "x" + sizeZ);
            long volume = (long) sizeX * sizeY * sizeZ;
            if (volume > 64L * 1024 * 1024) throw new IllegalArgumentException("Schematic too large: " + volume + " blocks");
            this.name = name;
            this.sizeX = sizeX;
            this.sizeY = sizeY;
            this.sizeZ = sizeZ;
            this.indices = new int[(int) volume];
            paletteId("minecraft:air"); // index 0 = air, so untouched cells read as air
        }

        public int paletteId(String canonicalState) {
            return lookup.computeIfAbsent(canonicalState, k -> {
                palette.add(k);
                return palette.size() - 1;
            });
        }

        public Builder set(int x, int y, int z, int paletteId) {
            if (x < 0 || y < 0 || z < 0 || x >= sizeX || y >= sizeY || z >= sizeZ)
                throw new IllegalArgumentException("Block outside the schematic at " + x + "," + y + "," + z);
            indices[(y * sizeZ + z) * sizeX + x] = paletteId;
            return this;
        }

        public Builder set(int x, int y, int z, String state) {
            return set(x, y, z, paletteId(canonical(state)));
        }

        public Builder blockEntity(int x, int y, int z, NbtCompound data) {
            if (x >= 0 && y >= 0 && z >= 0 && x < sizeX && y < sizeY && z < sizeZ) blockEntities.add(new BlockEntity(x, y, z, data));
            return this;
        }

        public Builder entityCount(int n) { entityCount = n; return this; }
        public Builder dataVersion(int v) { dataVersion = v; return this; }

        public Schematic build() {
            return new Schematic(this);
        }
    }
}
