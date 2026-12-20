package dev.valeria.vcc.core.schematic;

/** What a build looks like from above and at its base: the columns it covers, its ground layer and its gate. */
public final class Footprint {
    /** The main door: lower half position and the side of the build it opens to. */
    public record Gate(int x, int y, int z, String side, String facing) {}

    private final int sizeX, sizeZ;
    private final boolean[][] covered;
    private final int area;
    private final int groundLayer;
    private final Gate gate;

    private Footprint(int sizeX, int sizeZ, boolean[][] covered, int area, int groundLayer, Gate gate) {
        this.sizeX = sizeX;
        this.sizeZ = sizeZ;
        this.covered = covered;
        this.area = area;
        this.groundLayer = groundLayer;
        this.gate = gate;
    }

    public int sizeX() { return sizeX; }
    public int sizeZ() { return sizeZ; }
    public boolean covers(int x, int z) { return covered[x][z]; }
    public boolean[][] mask() { return covered; }
    public int area() { return area; }
    /** Lowest layer where at least half the footprint has blocks: the layer that should sit on the ground. */
    public int groundLayer() { return groundLayer; }
    /** Null when the build has no door. */
    public Gate gate() { return gate; }

    public static Footprint of(Schematic s) {
        int sx = s.sizeX(), sy = s.sizeY(), sz = s.sizeZ();
        boolean[][] covered = new boolean[sx][sz];
        int area = 0;
        for (int x = 0; x < sx; x++)
            for (int z = 0; z < sz; z++)
                for (int y = 0; y < sy; y++)
                    if (!Schematic.isAir(s.stateAt(x, y, z))) {
                        covered[x][z] = true;
                        area++;
                        break;
                    }
        int ground = 0;
        for (int y = 0; y < sy; y++) {
            int n = 0;
            for (int x = 0; x < sx; x++)
                for (int z = 0; z < sz; z++)
                    if (covered[x][z] && !Schematic.isAir(s.stateAt(x, y, z))) n++;
            if (area > 0 && n * 2 >= area) {
                ground = y;
                break;
            }
        }
        Gate best = null;
        int bestScore = Integer.MAX_VALUE;
        for (int y = 0; y < sy; y++)
            for (int z = 0; z < sz; z++)
                for (int x = 0; x < sx; x++) {
                    String st = s.stateAt(x, y, z);
                    if (!Schematic.blockId(st).endsWith("_door") || !"lower".equals(Schematic.property(st, "half"))) continue;
                    int[] d = {z, sx - 1 - x, sz - 1 - z, x}; // north, east, south, west
                    String[] names = {"north", "east", "south", "west"};
                    int side = 0;
                    for (int i = 1; i < 4; i++) if (d[i] < d[side]) side = i;
                    int score = d[side] * 1000 + y; // the door nearest an outer edge, then the lowest
                    if (score < bestScore) {
                        bestScore = score;
                        best = new Gate(x, y, z, names[side], Schematic.property(st, "facing"));
                    }
                }
        return new Footprint(sx, sz, covered, area, ground, best);
    }
}
