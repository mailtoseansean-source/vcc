package dev.valeria.vcc.core.world;

import org.junit.Test;

import static org.junit.Assert.*;

public class HeightSamplingTest {
    @Test
    public void smallAreasUseEveryBlock() {
        assertEquals(1, HeightSampling.autoStep(64, 64, 4096));
    }

    @Test
    public void largeAreasStepUntilUnderTheLimit() {
        assertEquals(4, HeightSampling.autoStep(256, 256, 4096)); // 64x64 = 4096
        assertEquals(2, HeightSampling.autoStep(128, 65, 4096));  // 64x33 = 2112
        assertEquals(3, HeightSampling.autoStep(129, 128, 4096)); // 2: 65x64 = 4160 too many
    }

    @Test
    public void columnsCountRoundsUp() {
        assertEquals(43, HeightSampling.columns(129, 3));
    }
}
