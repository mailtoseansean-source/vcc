package dev.valeria.vcc.core.world;

/** Picks how sparsely to sample a heightmap so the answer stays small enough to read. */
public final class HeightSampling {
    private HeightSampling() {}

    public static int columns(int size, int step) {
        return (size + step - 1) / step;
    }

    /** Smallest step (1 to 16) giving at most maxColumns samples; 16 if none does. */
    public static int autoStep(int sizeX, int sizeZ, int maxColumns) {
        for (int s = 1; s <= 16; s++) {
            if ((long) columns(sizeX, s) * columns(sizeZ, s) <= maxColumns) return s;
        }
        return 16;
    }
}
