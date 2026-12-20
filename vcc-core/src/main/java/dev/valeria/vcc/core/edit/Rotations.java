package dev.valeria.vcc.core.edit;

/** Clockwise right-angle rotations about the origin, matching vanilla StructureTemplate with pivot (0,0,0). */
public final class Rotations {
    private static final String[] SIDES = {"north", "east", "south", "west"};

    private Rotations() {}

    private static int check(int rot) {
        int r = ((rot % 360) + 360) % 360;
        if (r % 90 != 0) throw new IllegalArgumentException("rotation must be 0, 90, 180 or 270");
        return r;
    }

    public static int[] rotate(int x, int z, int rot) {
        return switch (check(rot)) {
            case 90 -> new int[]{-z, x};
            case 180 -> new int[]{-x, -z};
            case 270 -> new int[]{z, -x};
            default -> new int[]{x, z};
        };
    }

    public static int[] rotatedSize(int sx, int sz, int rot) {
        int r = check(rot);
        return r == 90 || r == 270 ? new int[]{sz, sx} : new int[]{sx, sz};
    }

    /** The smallest x and z a box of sx by sz occupies after rotation about the origin. */
    public static int[] minCorner(int sx, int sz, int rot) {
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        for (int[] c : new int[][]{{0, 0}, {sx - 1, 0}, {0, sz - 1}, {sx - 1, sz - 1}}) {
            int[] r = rotate(c[0], c[1], rot);
            minX = Math.min(minX, r[0]);
            minZ = Math.min(minZ, r[1]);
        }
        return new int[]{minX, minZ};
    }

    /** Where to place the template so its rotated box starts at (targetX, targetZ). */
    public static int[] placeOrigin(int targetX, int targetZ, int sx, int sz, int rot) {
        int[] m = minCorner(sx, sz, rot);
        return new int[]{targetX - m[0], targetZ - m[1]};
    }

    public static String rotateSide(String side, int rot) {
        int i = java.util.Arrays.asList(SIDES).indexOf(side);
        if (i < 0) throw new IllegalArgumentException("side must be north, east, south or west");
        return SIDES[(i + check(rot) / 90) % 4];
    }

    /** mask[x][z] rotated; the result is indexed from the rotated box's min corner. */
    public static boolean[][] rotateMask(boolean[][] mask, int rot) {
        int sx = mask.length, sz = mask[0].length;
        int[] size = rotatedSize(sx, sz, rot);
        int[] m = minCorner(sx, sz, rot);
        boolean[][] out = new boolean[size[0]][size[1]];
        for (int x = 0; x < sx; x++)
            for (int z = 0; z < sz; z++) {
                if (!mask[x][z]) continue;
                int[] r = rotate(x, z, rot);
                out[r[0] - m[0]][r[1] - m[1]] = true;
            }
        return out;
    }
}
