package dev.valeria.vcc.core.terrain;

import dev.valeria.vcc.core.edit.Rotations;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Scores where a footprint could sit. Lower score is better. Castles look natural on raised ground with the land
 * falling away from the gate, little cut into slopes, and no water, caves or trees under the walls.
 */
public final class SiteScorer {
    public static final int RING = 6;
    public static final double BASE_PERCENTILE = 0.6;

    public record Metrics(int area, double cutPerColumn, double fillPerColumn, int spread, double waterFrac, double voidFrac,
                          double treeFrac, double prominence, double pitFrac, double gateRise, String gateSide) {}

    /** x, z: the rotated footprint's min corner in world coordinates; baseY: where the build's ground layer goes. */
    public record Candidate(int x, int z, int rotation, int baseY, double score, Metrics metrics) {
        public String reasons() {
            Metrics m = metrics;
            StringBuilder b = new StringBuilder();
            b.append(m.prominence() >= 1 ? String.format(Locale.ROOT, "on a rise %.1f above its surroundings", m.prominence())
                    : m.prominence() <= -1 ? String.format(Locale.ROOT, "in a dip %.1f below its surroundings", -m.prominence()) : "level with its surroundings");
            b.append(String.format(Locale.ROOT, "; cut %.1f and fill %.1f blocks per column; ground varies %d", m.cutPerColumn(), m.fillPerColumn(), m.spread()));
            if (m.waterFrac() > 0) b.append(String.format(Locale.ROOT, "; %.0f%% over water", 100 * m.waterFrac()));
            if (m.voidFrac() > 0) b.append(String.format(Locale.ROOT, "; %.0f%% over caves", 100 * m.voidFrac()));
            if (m.treeFrac() > 0) b.append(String.format(Locale.ROOT, "; trees on %.0f%%", 100 * m.treeFrac()));
            if (m.gateSide() != null) {
                b.append("; gate faces ").append(m.gateSide());
                b.append(m.gateRise() < -0.5 ? " over falling ground" : m.gateRise() > 2 ? " into rising ground" : " over level ground");
            }
            return b.toString();
        }
    }

    private SiteScorer() {}

    /**
     * @param mask     footprint in the build's own orientation, mask[x][z]
     * @param gateSide side the gate is on in the build's own orientation, or null
     * @param stride   step between tried positions
     * @param top      how many non-overlapping candidates to return
     */
    public static List<Candidate> find(HeightGrid g, boolean[][] mask, String gateSide, int[] rotations, int stride, int top) {
        List<Candidate> all = new ArrayList<>();
        for (int rot : rotations) {
            boolean[][] m = Rotations.rotateMask(mask, rot);
            int w = m.length, l = m[0].length;
            for (int lx = 0; lx + w <= g.width(); lx += stride)
                for (int lz = 0; lz + l <= g.length(); lz += stride) {
                    Candidate c = evaluateRotated(g, m, gateSide == null ? null : Rotations.rotateSide(gateSide, rot), rot, lx, lz);
                    if (c != null) all.add(c);
                }
        }
        all.sort(Comparator.comparingDouble(Candidate::score).thenComparingInt(Candidate::x).thenComparingInt(Candidate::z).thenComparingInt(Candidate::rotation));
        List<Candidate> picked = new ArrayList<>();
        int sep = Math.max(1, Math.max(mask.length, mask[0].length) / 2);
        for (Candidate c : all) {
            boolean clash = false;
            for (Candidate p : picked) if (Math.abs(p.x() - c.x()) < sep && Math.abs(p.z() - c.z()) < sep) clash = true;
            if (!clash) picked.add(c);
            if (picked.size() >= top) break;
        }
        return picked;
    }

    /** One placement; x and z are world coordinates of the rotated footprint's min corner. Null if it can't be judged. */
    public static Candidate evaluate(HeightGrid g, boolean[][] mask, String gateSide, int rotation, int x, int z) {
        return evaluateRotated(g, Rotations.rotateMask(mask, rotation), gateSide == null ? null : Rotations.rotateSide(gateSide, rotation),
                rotation, x - g.originX(), z - g.originZ());
    }

    private static Candidate evaluateRotated(HeightGrid g, boolean[][] m, String side, int rot, int lx, int lz) {
        int w = m.length, l = m[0].length;
        List<Integer> hs = new ArrayList<>();
        int water = 0, voids = 0, trees = 0;
        for (int x = 0; x < w; x++)
            for (int z = 0; z < l; z++) {
                if (!m[x][z]) continue;
                int gx = lx + x, gz = lz + z;
                if (!g.known(gx, gz)) return null;
                hs.add(g.ground(gx, gz));
                if (g.water(gx, gz) > 0) water++;
                if (g.voids(gx, gz) >= 3) voids++;
                if (g.tree(gx, gz)) trees++;
            }
        int area = hs.size();
        if (area == 0) return null;
        int[] sorted = hs.stream().mapToInt(Integer::intValue).sorted().toArray();
        int groundTop = sorted[(int) Math.floor(BASE_PERCENTILE * (area - 1))];
        long cut = 0, fill = 0;
        for (int h : sorted) {
            if (h > groundTop) cut += h - groundTop;
            else fill += groundTop - h;
        }
        double ringSum = 0;
        int ringN = 0, pit = 0;
        for (int x = -RING; x < w + RING; x++)
            for (int z = -RING; z < l + RING; z++) {
                boolean inMask = x >= 0 && z >= 0 && x < w && z < l && m[x][z];
                if (inMask) continue;
                int gx = lx + x, gz = lz + z;
                if (!g.known(gx, gz)) continue;
                int h = g.ground(gx, gz);
                ringSum += h;
                ringN++;
                if (h > groundTop + 2) pit++;
            }
        double prominence = ringN == 0 ? 0 : groundTop - ringSum / ringN;
        double pitFrac = ringN == 0 ? 0 : (double) pit / ringN;
        double gateRise = 0;
        double gateWater = 0;
        if (side != null) {
            double sum = 0;
            int n = 0, wet = 0;
            for (int out = 1; out <= 8; out++) {
                for (int across = 0; across < 5; across++) {
                    int gx, gz;
                    switch (side) {
                        case "north" -> { gx = lx + w / 2 - 2 + across; gz = lz - out; }
                        case "south" -> { gx = lx + w / 2 - 2 + across; gz = lz + l - 1 + out; }
                        case "west" -> { gx = lx - out; gz = lz + l / 2 - 2 + across; }
                        default -> { gx = lx + w - 1 + out; gz = lz + l / 2 - 2 + across; }
                    }
                    if (!g.known(gx, gz)) continue;
                    sum += g.ground(gx, gz);
                    n++;
                    if (g.water(gx, gz) > 0) wet++;
                }
            }
            if (n > 0) {
                gateRise = sum / n - groundTop;
                gateWater = (double) wet / n;
            }
        }
        double gatePenalty = side == null ? 0
                : 0.8 * Math.max(-3, Math.min(6, gateRise)) + (gateRise > 2 ? 2 * (gateRise - 2) : 0) + 10 * gateWater;
        double cutPer = (double) cut / area, fillPer = (double) fill / area;
        double waterFrac = (double) water / area, voidFrac = (double) voids / area, treeFrac = (double) trees / area;
        int spread = sorted[area - 1] - sorted[0];
        double score = 3 * cutPer + fillPer + 40 * waterFrac + 25 * voidFrac + 6 * treeFrac + 20 * pitFrac + gatePenalty
                - 1.5 * Math.max(-5, Math.min(10, prominence)) + 0.2 * spread;
        Metrics metrics = new Metrics(area, round(cutPer), round(fillPer), spread, round(waterFrac), round(voidFrac), round(treeFrac),
                round(prominence), round(pitFrac), round(gateRise), side);
        return new Candidate(g.originX() + lx, g.originZ() + lz, rot, groundTop + 1, round(score), metrics);
    }

    private static double round(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    @SuppressWarnings("unused")
    private static String debug(int[] a) {
        return Arrays.toString(a);
    }
}
