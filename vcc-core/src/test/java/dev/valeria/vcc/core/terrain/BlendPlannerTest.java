package dev.valeria.vcc.core.terrain;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

public class BlendPlannerTest {
    private static Map<Long, Integer> targets(BlendPlanner.Plan p, HeightGrid g) {
        Map<Long, Integer> t = new HashMap<>();
        for (int x = 0; x < g.width(); x++) for (int z = 0; z < g.length(); z++) t.put(((long) x << 32) | z, g.ground(x, z));
        for (BlendPlanner.Change c : p.changes()) t.put(((long) (c.x() - g.originX()) << 32) | (c.z() - g.originZ()), c.to());
        return t;
    }

    @Test
    public void raisesGroundToTheBaseAndEasesOut() {
        HeightGrid g = SiteScorerTest.flat(60, 60, 60);
        BlendPlanner.Plan p = BlendPlanner.plan(g, SiteScorerTest.square(10), 20, 20, 64, 3, 14, 7L);
        Map<Long, Integer> t = targets(p, g);
        for (int x = 20; x < 30; x++) for (int z = 20; z < 30; z++) assertEquals(64, (int) t.get(((long) x << 32) | z));
        assertEquals("far away stays put", 60, (int) t.get(((long) 2 << 32) | 2));
        int maxStep = 0;
        for (int x = 1; x < 59; x++)
            for (int z = 1; z < 59; z++) {
                int h = t.get(((long) x << 32) | z);
                maxStep = Math.max(maxStep, Math.abs(h - t.get(((long) (x + 1) << 32) | z)));
                maxStep = Math.max(maxStep, Math.abs(h - t.get(((long) x << 32) | (z + 1))));
            }
        assertTrue("steepest step " + maxStep, maxStep <= 2);
        assertTrue(p.raised() > 0);
        assertEquals(0, p.lowered());
        assertEquals(4, p.maxRaise());
    }

    @Test
    public void cutsDownIntoHigherGround() {
        HeightGrid g = SiteScorerTest.flat(50, 50, 70);
        BlendPlanner.Plan p = BlendPlanner.plan(g, SiteScorerTest.square(8), 20, 20, 64, 3, 14, 3L);
        Map<Long, Integer> t = targets(p, g);
        assertEquals(64, (int) t.get(((long) 24 << 32) | 24));
        assertTrue(p.lowered() > 0);
        assertEquals(6, p.maxCut());
    }

    @Test
    public void transitionEdgeIsNotAStraightLine() {
        HeightGrid g = SiteScorerTest.flat(80, 80, 56);
        BlendPlanner.Plan p = BlendPlanner.plan(g, SiteScorerTest.square(30), 25, 25, 64, 3, 16, 11L);
        Map<Long, Integer> t = targets(p, g);
        // along the north side, find how far out (in -z) the change reaches for each x; it must vary within any 8 columns
        int[] reach = new int[30];
        for (int i = 0; i < 30; i++) {
            int x = 25 + i, r = 0;
            for (int z = 24; z >= 0; z--) if (t.get(((long) x << 32) | z) != 56) r = 25 - z;
            reach[i] = r;
        }
        for (int start = 0; start + 8 <= 30; start++) {
            boolean varies = false;
            for (int i = start + 1; i < start + 8; i++) if (reach[i] != reach[start]) varies = true;
            assertTrue("straight edge over x " + (25 + start) + ".." + (32 + start), varies);
        }
    }

    @Test
    public void unknownColumnsAreLeftAlone() {
        HeightGrid g = SiteScorerTest.flat(40, 40, 60);
        g.setUnknown(5, 5);
        BlendPlanner.Plan p = BlendPlanner.plan(g, SiteScorerTest.square(6), 8, 8, 64, 3, 12, 1L);
        for (BlendPlanner.Change c : p.changes()) assertFalse(c.x() == 5 && c.z() == 5);
    }

    // Review 9: callers sample at least reach(maxRadius) around the footprint, so the blend never stops at the sample edge.
    @Test
    public void changesStayWithinReach() {
        HeightGrid g = SiteScorerTest.flat(120, 120, 30);
        int maxR = 24;
        BlendPlanner.Plan p = BlendPlanner.plan(g, SiteScorerTest.square(10), 55, 55, 64, 3, maxR, 5L);
        int reach = BlendPlanner.reach(maxR);
        for (BlendPlanner.Change c : p.changes()) {
            int dx = Math.max(0, Math.max(55 - c.x(), c.x() - 64)), dz = Math.max(0, Math.max(55 - c.z(), c.z() - 64));
            assertTrue("change at distance " + Math.hypot(dx, dz) + " beyond reach " + reach, Math.hypot(dx, dz) <= reach);
        }
    }
}
