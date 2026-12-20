package dev.valeria.vcc.core.world;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;

import static org.junit.Assert.*;

public class PaletteEncoderTest {
    @Test
    public void deduplicatesInFirstSeenOrder() {
        Box b = Box.of(0, 0, 0, 1, 0, 1); // 4 blocks
        PaletteEncoder p = new PaletteEncoder();
        p.add("minecraft:stone");
        p.add("minecraft:air");
        p.add("minecraft:stone");
        p.add("minecraft:oak_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]");
        JsonObject json = p.toJson(b);
        assertEquals(JsonParser.parseString("[0,0,0,1,0,1]"), json.get("box"));
        assertEquals(JsonParser.parseString("[\"minecraft:stone\",\"minecraft:air\",\"minecraft:oak_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]\"]"), json.get("palette"));
        assertEquals(JsonParser.parseString("[0,1,0,2]"), json.get("indices"));
        assertEquals("y,z,x", json.get("order").getAsString());
    }

    @Test(expected = IllegalStateException.class)
    public void wrongCountIsRejected() {
        PaletteEncoder p = new PaletteEncoder();
        p.add("minecraft:stone");
        p.toJson(Box.of(0, 0, 0, 1, 0, 0));
    }
}
