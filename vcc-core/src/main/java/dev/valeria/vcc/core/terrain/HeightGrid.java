package dev.valeria.vcc.core.terrain;

/**
 * Ground facts for a rectangle of columns: top ground block y, water depth above it, trees (logs or leaves above the
 * ground) and voids (air or cave blocks within 8 below the ground). Columns can be unknown (not loaded).
 */
public final class HeightGrid {
    private final int originX, originZ, width, length;
    private final int[] ground, water, voids;
    private final boolean[] tree, known;

    public HeightGrid(int originX, int originZ, int width, int length) {
        this.originX = originX;
        this.originZ = originZ;
        this.width = width;
        this.length = length;
        int n = width * length;
        ground = new int[n];
        water = new int[n];
        voids = new int[n];
        tree = new boolean[n];
        known = new boolean[n];
    }

    public int originX() { return originX; }
    public int originZ() { return originZ; }
    public int width() { return width; }
    public int length() { return length; }

    private int i(int x, int z) { return z * width + x; }

    public boolean inside(int x, int z) { return x >= 0 && z >= 0 && x < width && z < length; }

    /** Local coordinates (0-based). */
    public void set(int x, int z, int groundY, int waterDepth, boolean trees, int voidCount) {
        int k = i(x, z);
        ground[k] = groundY;
        water[k] = waterDepth;
        tree[k] = trees;
        voids[k] = voidCount;
        known[k] = true;
    }

    public void setUnknown(int x, int z) { known[i(x, z)] = false; }
    public boolean known(int x, int z) { return inside(x, z) && known[i(x, z)]; }
    public int ground(int x, int z) { return ground[i(x, z)]; }
    public int water(int x, int z) { return water[i(x, z)]; }
    public boolean tree(int x, int z) { return tree[i(x, z)]; }
    public int voids(int x, int z) { return voids[i(x, z)]; }
}
