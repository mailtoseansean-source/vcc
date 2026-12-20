package dev.valeria.vcc.core.terrain;

/** The y range a terrain column edit can touch, so the backup covers all of it. */
public final class ColumnRange {
    private ColumnRange() {}

    /**
     * @param from  ground top before
     * @param to    ground top after
     * @param top   highest non-air block in the column (trees and plants included)
     * @param clear whether trees and plants above the ground are cleared
     * @return {lowY, highY}, or null when the column isn't touched
     */
    public static int[] touched(int from, int to, int top, boolean clear) {
        if (to > from) return new int[]{from, clear ? Math.max(to, top) : to};
        if (to < from) return new int[]{to, Math.max(from, top)};
        return clear && top > from ? new int[]{from + 1, top} : null;
    }
}
