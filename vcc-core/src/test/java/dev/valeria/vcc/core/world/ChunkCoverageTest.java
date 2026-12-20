package dev.valeria.vcc.core.world;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class ChunkCoverageTest {
    @Test
    public void boxAcrossBordersCoversNineChunks() {
        List<int[]> chunks = ChunkCoverage.chunksOf(Box.of(-1, 0, -1, 16, 0, 16));
        assertEquals(9, chunks.size());
        assertArrayEquals(new int[]{-1, -1}, chunks.get(0));
        assertArrayEquals(new int[]{1, 1}, chunks.get(8));
    }

    @Test
    public void singleChunk() {
        assertEquals(1, ChunkCoverage.chunksOf(Box.of(0, 0, 0, 15, 300, 15)).size());
    }

    @Test
    public void describeMissingNamesChunksAndBlocks() {
        String s = ChunkCoverage.describeMissing(List.of(new int[]{2, -3}, new int[]{3, -3}));
        assertTrue(s.contains("[2,-3]"));
        assertTrue(s.contains("[3,-3]"));
        assertTrue(s.contains("x 32..47"));
        assertTrue(s.toLowerCase().contains("not loaded"));
    }
}
