package dev.valeria.vcc.core.image;

/** Scales a size down (never up) so the longer side is at most maxSide. */
public final class ImageSizing {
    private ImageSizing() {}

    public static int[] fit(int w, int h, int maxSide) {
        int longest = Math.max(w, h);
        if (longest <= maxSide) return new int[]{w, h};
        double s = (double) maxSide / longest;
        return new int[]{Math.max(1, (int) Math.round(w * s)), Math.max(1, (int) Math.round(h * s))};
    }
}
