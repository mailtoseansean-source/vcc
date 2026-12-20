package dev.valeria.vcc.core.world;

import org.junit.Test;

import static org.junit.Assert.*;

public class BoxTest {
    @Test
    public void cornersAreSorted() {
        Box b = Box.of(5, 70, -3, 1, 64, 2);
        assertEquals(new Box(1, 64, -3, 5, 70, 2), b);
        assertEquals(5L * 7 * 6, b.volume());
        assertEquals(5, b.sizeX());
        assertEquals(7, b.sizeY());
        assertEquals(6, b.sizeZ());
    }

    @Test
    public void volumeLimit() {
        Box.of(0, 0, 0, 31, 31, 31).requireVolumeAtMost(32768);
        try {
            Box.of(0, 0, 0, 31, 31, 32).requireVolumeAtMost(32768);
            fail();
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("33792"));
            assertTrue(e.getMessage().contains("32768"));
        }
    }
}
