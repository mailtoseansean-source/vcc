package dev.valeria.vcc.core.terrain;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class SiteScorerTest {
    static boolean[][] square(int n) {
        boolean[][] m = new boolean[n][n];
        for (boolean[] row : m) java.util.Arrays.fill(row, true);
        return m;
    }

    static HeightGrid flat(int w, int l, int y) {
        HeightGrid g = new HeightGrid(0, 0, w, l);
        for (int x = 0; x < w; x++) for (int z = 0; z < l; z++) g.set(x, z, y, 0, false, 0);
        return g;
    }

    @Test
    public void hillTopBeatsFlatPlain() {
        HeightGrid g = flat(90, 50, 64);
        for (int x = 0; x < 90; x++)
            for (int z = 0; z < 50; z++) {
                double d2 = Math.pow(x - 25, 2) + Math.pow(z - 25, 2);
                g.set(x, z, 64 + (int) Math.round(8 * Math.exp(-d2 / (2 * 12 * 12))), 0, false, 0);
            }
        List<SiteScorer.Candidate> c = SiteScorer.find(g, square(8), null, new int[]{0}, 2, 3);
        SiteScorer.Candidate best = c.get(0);
        double cx = best.x() + 3.5, cz = best.z() + 3.5;
        assertTrue("best site " + best + " should be near the hilltop", Math.hypot(cx - 25, cz - 25) < 8);
        assertTrue(best.metrics().prominence() > 1);
    }

    @Test
    public void waterIsAvoided() {
        HeightGrid g = flat(60, 30, 64);
        for (int x = 0; x < 25; x++) for (int z = 0; z < 30; z++) g.set(x, z, 61, 3, false, 0);
        SiteScorer.Candidate best = SiteScorer.find(g, square(8), null, new int[]{0}, 2, 1).get(0);
        assertTrue("best " + best, best.x() >= 25);
        assertEquals(0, best.metrics().waterFrac(), 0);
    }

    @Test
    public void sunkenPitIsAvoided() {
        HeightGrid g = flat(70, 40, 64);
        for (int x = 30; x < 42; x++) for (int z = 10; z < 22; z++) g.set(x, z, 58, 0, false, 0);
        SiteScorer.Candidate best = SiteScorer.find(g, square(8), null, new int[]{0}, 2, 1).get(0);
        boolean inPit = best.x() >= 28 && best.x() <= 36 && best.z() >= 8 && best.z() <= 16;
        assertFalse("best " + best + " sits in the pit", inPit);
    }

    @Test
    public void voidsAndTreesArePenalised() {
        HeightGrid g = flat(50, 20, 64);
        for (int x = 0; x < 25; x++) for (int z = 0; z < 20; z++) g.set(x, z, 64, 0, true, 5);
        SiteScorer.Candidate best = SiteScorer.find(g, square(6), null, new int[]{0}, 2, 1).get(0);
        assertTrue("best " + best, best.x() >= 25);
    }

    @Test
    public void gateFacesDownhill() {
        HeightGrid g = flat(60, 60, 64);
        for (int x = 0; x < 60; x++) for (int z = 0; z < 60; z++) g.set(x, z, 64 + x / 3, 0, false, 0);
        SiteScorer.Candidate best = SiteScorer.find(g, square(9), "north", new int[]{0, 90, 180, 270}, 3, 1).get(0);
        assertEquals("gate should face west, downhill; got " + best, "west", best.metrics().gateSide());
        assertEquals(270, best.rotation());
    }

    @Test
    public void candidatesDoNotOverlapMuch() {
        HeightGrid g = flat(60, 60, 64);
        List<SiteScorer.Candidate> c = SiteScorer.find(g, square(10), null, new int[]{0}, 2, 4);
        assertEquals(4, c.size());
        for (int i = 0; i < c.size(); i++)
            for (int j = i + 1; j < c.size(); j++)
                assertTrue(Math.abs(c.get(i).x() - c.get(j).x()) >= 5 || Math.abs(c.get(i).z() - c.get(j).z()) >= 5);
    }

    @Test
    public void baseSitsHighSoLessIsCutOutOfTheSlope() {
        HeightGrid g = flat(40, 40, 64);
        for (int x = 0; x < 40; x++) for (int z = 0; z < 40; z++) g.set(x, z, 60 + x / 4, 0, false, 0);
        SiteScorer.Candidate c = SiteScorer.evaluate(g, square(10), null, 0, 10, 10);
        // ground under the footprint runs 62..64; the castle's bottom layer goes one above the 60th percentile
        assertTrue(c.baseY() >= 64 && c.baseY() <= 65);
        assertTrue(c.metrics().cutPerColumn() < c.metrics().fillPerColumn() + 1.5);
    }

    @Test
    public void unknownColumnsAreNeverChosen() {
        HeightGrid g = flat(40, 20, 64);
        for (int x = 0; x < 20; x++) for (int z = 0; z < 20; z++) g.setUnknown(x, z);
        for (SiteScorer.Candidate c : SiteScorer.find(g, square(6), null, new int[]{0}, 1, 5)) assertTrue(c.x() >= 20);
    }
}
