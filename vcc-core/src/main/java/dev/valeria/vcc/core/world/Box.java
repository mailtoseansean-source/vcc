package dev.valeria.vcc.core.world;

/** An inclusive block box with sorted corners. */
public record Box(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
    public static Box of(int x1, int y1, int z1, int x2, int y2, int z2) {
        return new Box(Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2), Math.max(x1, x2), Math.max(y1, y2), Math.max(z1, z2));
    }

    public int sizeX() { return maxX - minX + 1; }
    public int sizeY() { return maxY - minY + 1; }
    public int sizeZ() { return maxZ - minZ + 1; }

    public long volume() {
        return (long) sizeX() * sizeY() * sizeZ();
    }

    public void requireVolumeAtMost(long max) {
        long v = volume();
        if (v > max) throw new IllegalArgumentException("Box holds " + v + " blocks; the limit is " + max + ". Split it into smaller boxes.");
    }
}
