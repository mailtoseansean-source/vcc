package dev.valeria.vcc.core.schematic;

import org.junit.Test;

import static org.junit.Assert.*;

public class FootprintTest {
    @Test
    public void tinyCastleFootprintBaseAndGate() throws Exception {
        Footprint f = Footprint.of(SchematicReadersTest.load("tiny.schem"));
        assertEquals(7, f.sizeX());
        assertEquals(6, f.sizeZ());
        assertTrue(f.covers(0, 0));
        assertFalse("missing corner", f.covers(6, 5));
        assertEquals(41, f.area());
        assertEquals(0, f.groundLayer());
        assertNotNull(f.gate());
        assertEquals(3, f.gate().x());
        assertEquals(1, f.gate().y());
        assertEquals(0, f.gate().z());
        assertEquals("north", f.gate().side());
    }
}
