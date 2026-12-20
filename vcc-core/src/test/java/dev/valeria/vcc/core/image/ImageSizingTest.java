package dev.valeria.vcc.core.image;

import org.junit.Test;

import static org.junit.Assert.*;

public class ImageSizingTest {
    @Test
    public void scalesDownToMaxSide() {
        assertArrayEquals(new int[]{1280, 720}, ImageSizing.fit(2560, 1440, 1280));
        assertArrayEquals(new int[]{720, 1280}, ImageSizing.fit(1440, 2560, 1280));
    }

    @Test
    public void smallImagesAreUnchanged() {
        assertArrayEquals(new int[]{800, 600}, ImageSizing.fit(800, 600, 1280));
    }

    @Test
    public void neverZero() {
        assertArrayEquals(new int[]{1280, 1}, ImageSizing.fit(100000, 10, 1280));
    }
}
