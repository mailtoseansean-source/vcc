package dev.valeria.vcc.core.world;

import java.util.ArrayList;
import java.util.List;

/** Which 16x16 chunk columns a box touches. */
public final class ChunkCoverage {
    private ChunkCoverage() {}

    /** Chunk [x, z] pairs, x outer then z, both ascending. */
    public static List<int[]> chunksOf(Box b) {
        List<int[]> out = new ArrayList<>();
        for (int cx = b.minX() >> 4; cx <= b.maxX() >> 4; cx++)
            for (int cz = b.minZ() >> 4; cz <= b.maxZ() >> 4; cz++)
                out.add(new int[]{cx, cz});
        return out;
    }

    public static String describeMissing(List<int[]> missing) {
        StringBuilder b = new StringBuilder("Chunks not loaded on this client: ");
        int shown = Math.min(missing.size(), 20);
        for (int i = 0; i < shown; i++) {
            int[] c = missing.get(i);
            if (i > 0) b.append(", ");
            b.append('[').append(c[0]).append(',').append(c[1]).append("] (x ")
                    .append(c[0] * 16).append("..").append(c[0] * 16 + 15).append(", z ")
                    .append(c[1] * 16).append("..").append(c[1] * 16 + 15).append(')');
        }
        if (missing.size() > shown) b.append(" and ").append(missing.size() - shown).append(" more");
        return b.append(". Move the player closer or raise the render distance, then try again.").toString();
    }
}
