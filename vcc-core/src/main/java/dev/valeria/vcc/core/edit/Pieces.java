package dev.valeria.vcc.core.edit;

import java.util.ArrayList;
import java.util.List;

/** Splits a box into pieces no bigger than a cube of side max, so big jobs run a few pieces per tick. */
public final class Pieces {
    /** Offset (x, y, z) inside the box and size (w, h, l). */
    public record Piece(int x, int y, int z, int w, int h, int l) {
        public long volume() {
            return (long) w * h * l;
        }
    }

    private Pieces() {}

    /** Ordered bottom layer first (y outer), then z, then x. */
    public static List<Piece> split(int sx, int sy, int sz, int max) {
        List<Piece> out = new ArrayList<>();
        for (int y = 0; y < sy; y += max)
            for (int z = 0; z < sz; z += max)
                for (int x = 0; x < sx; x += max)
                    out.add(new Piece(x, y, z, Math.min(max, sx - x), Math.min(max, sy - y), Math.min(max, sz - z)));
        return out;
    }
}
