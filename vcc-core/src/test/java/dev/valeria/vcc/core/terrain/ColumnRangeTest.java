package dev.valeria.vcc.core.terrain;

import org.junit.Test;

import static org.junit.Assert.*;

public class ColumnRangeTest {
    // Review 2: the backup must cover every y a column edit can touch.
    @Test
    public void raiseTouchesOldTopToNewTop() {
        assertArrayEquals(new int[]{60, 64}, ColumnRange.touched(60, 64, 60, false));
    }

    @Test
    public void raiseWithTreeClearingReachesTheCrown() {
        assertArrayEquals(new int[]{60, 75}, ColumnRange.touched(60, 64, 75, true));
    }

    @Test
    public void cutTouchesNewTopToOldTopAndAnythingAbove() {
        assertArrayEquals(new int[]{64, 80}, ColumnRange.touched(70, 64, 80, false));
    }

    @Test
    public void clearingOnlyTouchesAboveTheGround() {
        assertArrayEquals(new int[]{61, 72}, ColumnRange.touched(60, 60, 72, true));
    }

    @Test
    public void untouchedColumnIsNull() {
        assertNull(ColumnRange.touched(60, 60, 70, false));
    }
}
