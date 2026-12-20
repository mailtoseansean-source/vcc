package dev.valeria.vcc.core.edit;

import org.junit.Test;

import static org.junit.Assert.*;

public class RotationsTest {
    @Test
    public void rotatesLikeVanillaAboutTheOrigin() {
        assertArrayEquals(new int[]{3, 5}, Rotations.rotate(3, 5, 0));
        assertArrayEquals(new int[]{-5, 3}, Rotations.rotate(3, 5, 90));
        assertArrayEquals(new int[]{-3, -5}, Rotations.rotate(3, 5, 180));
        assertArrayEquals(new int[]{5, -3}, Rotations.rotate(3, 5, 270));
    }

    @Test
    public void originPutsTheRotatedMinCornerOnTheTarget() {
        // 7 wide (x) by 6 long (z), rotated 90: occupies x -5..0, z 0..6 relative to the origin
        assertArrayEquals(new int[]{-5, 0}, Rotations.minCorner(7, 6, 90));
        assertArrayEquals(new int[]{6, 7}, Rotations.rotatedSize(7, 6, 90));
        assertArrayEquals(new int[]{105, 200}, Rotations.placeOrigin(100, 200, 7, 6, 90));
        for (int rot : new int[]{0, 90, 180, 270}) {
            int[] o = Rotations.placeOrigin(10, 20, 7, 6, rot);
            int[] size = Rotations.rotatedSize(7, 6, rot);
            int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
            for (int x = 0; x < 7; x++)
                for (int z = 0; z < 6; z++) {
                    int[] r = Rotations.rotate(x, z, rot);
                    minX = Math.min(minX, o[0] + r[0]);
                    minZ = Math.min(minZ, o[1] + r[1]);
                    maxX = Math.max(maxX, o[0] + r[0]);
                    maxZ = Math.max(maxZ, o[1] + r[1]);
                }
            assertEquals("rot " + rot, 10, minX);
            assertEquals("rot " + rot, 20, minZ);
            assertEquals("rot " + rot, 10 + size[0] - 1, maxX);
            assertEquals("rot " + rot, 20 + size[1] - 1, maxZ);
        }
    }

    @Test
    public void sidesTurnClockwise() {
        assertEquals("east", Rotations.rotateSide("north", 90));
        assertEquals("south", Rotations.rotateSide("north", 180));
        assertEquals("west", Rotations.rotateSide("north", 270));
        assertEquals("north", Rotations.rotateSide("west", 90));
    }

    @Test
    public void rotatesAMaskFromItsMinCorner() {
        boolean[][] m = new boolean[3][2]; // x 0..2, z 0..1
        m[2][0] = true;                    // the east end of the north row
        boolean[][] r = Rotations.rotateMask(m, 90); // 2 wide, 3 long
        assertEquals(2, r.length);
        assertEquals(3, r[0].length);
        assertTrue(r[1][2]); // north-east corner turns to south-east
        int count = 0;
        for (boolean[] row : r) for (boolean b : row) if (b) count++;
        assertEquals(1, count);
    }

    @Test(expected = IllegalArgumentException.class)
    public void onlyRightAngles() {
        Rotations.rotate(1, 1, 45);
    }
}
