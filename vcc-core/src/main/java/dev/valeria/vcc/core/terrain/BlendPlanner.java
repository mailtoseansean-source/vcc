package dev.valeria.vcc.core.terrain;

import java.util.ArrayList;
import java.util.List;

/**
 * Plans new ground heights so a footprint sits on level ground at groundTop and the land eases back to its old shape
 * around it. The ease-out radius grows with the height difference and wobbles with smooth noise, so the edge of the
 * reshaped ground never runs straight for long (the seven-block rule).
 */
public final class BlendPlanner {
    public record Change(int x, int z, int from, int to) {}

    public record Plan(List<Change> changes, long raised, long lowered, int maxRaise, int maxCut) {}

    /** The most the noise can stretch the radius. */
    public static final double MAX_STRETCH = 1.35;

    private BlendPlanner() {}

    /** No change lies farther than this from the footprint, so sample at least this far around it. */
    public static int reach(int maxRadius) {
        return (int) Math.ceil(maxRadius * MAX_STRETCH) + 1;
    }

    /**
     * @param mask      the footprint as it will stand (already rotated), mask[x][z]
     * @param ox        world x of the footprint's min corner
     * @param oz        world z of the footprint's min corner
     * @param groundTop y of the top ground block under the build (one below its ground layer)
     */
    public static Plan plan(HeightGrid g, boolean[][] mask, int ox, int oz, int groundTop, int minRadius, int maxRadius, long seed) {
        int w = g.width(), l = g.length();
        int lx = ox - g.originX(), lz = oz - g.originZ();
        double inf = 1e9;
        double[] d = new double[w * l];
        java.util.Arrays.fill(d, inf);
        for (int x = 0; x < mask.length; x++)
            for (int z = 0; z < mask[0].length; z++)
                if (mask[x][z] && g.inside(lx + x, lz + z)) d[(lz + z) * w + lx + x] = 0;
        double s2 = Math.sqrt(2);
        for (int z = 0; z < l; z++)
            for (int x = 0; x < w; x++) {
                int k = z * w + x;
                if (x > 0) d[k] = Math.min(d[k], d[k - 1] + 1);
                if (z > 0) d[k] = Math.min(d[k], d[k - w] + 1);
                if (x > 0 && z > 0) d[k] = Math.min(d[k], d[k - w - 1] + s2);
                if (x < w - 1 && z > 0) d[k] = Math.min(d[k], d[k - w + 1] + s2);
            }
        for (int z = l - 1; z >= 0; z--)
            for (int x = w - 1; x >= 0; x--) {
                int k = z * w + x;
                if (x < w - 1) d[k] = Math.min(d[k], d[k + 1] + 1);
                if (z < l - 1) d[k] = Math.min(d[k], d[k + w] + 1);
                if (x < w - 1 && z < l - 1) d[k] = Math.min(d[k], d[k + w + 1] + s2);
                if (x > 0 && z < l - 1) d[k] = Math.min(d[k], d[k + w - 1] + s2);
            }
        List<Change> changes = new ArrayList<>();
        long raised = 0, lowered = 0;
        int maxRaise = 0, maxCut = 0;
        for (int z = 0; z < l; z++)
            for (int x = 0; x < w; x++) {
                if (!g.known(x, z)) continue;
                double dist = d[z * w + x];
                int h = g.ground(x, z);
                int target;
                if (dist == 0) {
                    target = groundTop;
                } else {
                    int delta = groundTop - h;
                    if (delta == 0) continue;
                    double r = Math.max(minRadius, Math.min(maxRadius, Math.abs(delta) * 2.0));
                    r *= 0.6 + 0.35 * noise(g.originX() + x, g.originZ() + z, seed, 4.0) + 0.4 * noise(g.originX() + x, g.originZ() + z, seed + 1, 2.0);
                    double t = dist / r;
                    if (t >= 1) continue;
                    double ease = 1 - t * t * (3 - 2 * t);
                    target = (int) Math.round(h + delta * ease);
                }
                if (target == h) continue;
                changes.add(new Change(g.originX() + x, g.originZ() + z, h, target));
                if (target > h) {
                    raised += target - h;
                    maxRaise = Math.max(maxRaise, target - h);
                } else {
                    lowered += h - target;
                    maxCut = Math.max(maxCut, h - target);
                }
            }
        return new Plan(changes, raised, lowered, maxRaise, maxCut);
    }

    /** Smooth value noise in [0, 1] with features about `scale` blocks across. */
    static double noise(int x, int z, long seed, double scale) {
        double fx = x / scale, fz = z / scale;
        int ix = (int) Math.floor(fx), iz = (int) Math.floor(fz);
        double tx = fx - ix, tz = fz - iz;
        tx = tx * tx * (3 - 2 * tx);
        tz = tz * tz * (3 - 2 * tz);
        double a = hash(ix, iz, seed), b = hash(ix + 1, iz, seed), c = hash(ix, iz + 1, seed), e = hash(ix + 1, iz + 1, seed);
        return (a * (1 - tx) + b * tx) * (1 - tz) + (c * (1 - tx) + e * tx) * tz;
    }

    private static double hash(int x, int z, long seed) {
        long h = seed * 0x9E3779B97F4A7C15L + x * 0xC2B2AE3D27D4EB4FL + z * 0x165667B19E3779F9L;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        return (h >>> 11) / (double) (1L << 53);
    }
}
