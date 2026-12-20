package dev.valeria.vcc.core.schematic;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.valeria.vcc.core.nbt.NbtCompound;
import org.junit.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class SchematicReadersTest {
    static Schematic load(String name) throws Exception {
        try (InputStream in = SchematicReadersTest.class.getResourceAsStream("/fixtures/" + name)) {
            assertNotNull("fixture " + name, in);
            return SchematicReaders.read(name, in);
        }
    }

    private static List<String> nonAir(Schematic s) {
        List<String> out = new ArrayList<>();
        for (int x = 0; x < s.sizeX(); x++)
            for (int y = 0; y < s.sizeY(); y++)
                for (int z = 0; z < s.sizeZ(); z++) {
                    String st = s.stateAt(x, y, z);
                    if (!Schematic.isAir(st)) out.add(x + "," + y + "," + z + "," + st);
                }
        return out;
    }

    private static List<String> expectedTiny() throws Exception {
        try (InputStream in = SchematicReadersTest.class.getResourceAsStream("/fixtures/expected_tiny.json")) {
            JsonObject o = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            List<String> out = new ArrayList<>();
            for (var e : o.getAsJsonArray("blocks")) {
                JsonArray a = e.getAsJsonArray();
                out.add(a.get(0).getAsInt() + "," + a.get(1).getAsInt() + "," + a.get(2).getAsInt() + "," + a.get(3).getAsString());
            }
            return out;
        }
    }

    private static void assertTiny(Schematic s) throws Exception {
        assertEquals(7, s.sizeX());
        assertEquals(5, s.sizeY());
        assertEquals(6, s.sizeZ());
        assertEquals(4671, s.dataVersion());
        List<String> got = nonAir(s);
        List<String> want = expectedTiny();
        java.util.Collections.sort(got);
        java.util.Collections.sort(want);
        assertEquals(want, got);
    }

    @Test public void readsSpongeV2() throws Exception { assertTiny(load("tiny.schem")); }
    @Test public void readsLitematic() throws Exception { assertTiny(load("tiny.litematic")); }
    @Test public void readsVanillaStructure() throws Exception { assertTiny(load("tiny.nbt")); }

    @Test
    public void readsSpongeV3WithBlockEntityAndEntityCount() throws Exception {
        Schematic s = load("tiny_v3.schem");
        assertTiny(s);
        assertEquals(1, s.blockEntities().size());
        Schematic.BlockEntity be = s.blockEntities().get(0);
        assertEquals(1, be.x());
        assertEquals(1, be.y());
        assertEquals(1, be.z());
        NbtCompound data = be.data();
        assertEquals("minecraft:chest", data.getString("id"));
        assertEquals("minecraft:diamond", data.getList("Items").compound(0).getString("id"));
        assertFalse("position keys are stripped", data.contains("Pos") || data.contains("x"));
        assertEquals(1, s.entityCount());
    }

    @Test
    public void mergesLitematicRegionsIncludingNegativeSizes() throws Exception {
        Schematic s = load("two_regions.litematic");
        assertEquals(11, s.sizeX());
        assertEquals(2, s.sizeY());
        assertEquals(6, s.sizeZ());
        assertEquals("minecraft:stone", s.stateAt(0, 0, 0));
        assertEquals("minecraft:gold_block", s.stateAt(2, 1, 1));
        assertEquals("minecraft:diamond_block", s.stateAt(10, 0, 5));
        assertEquals("minecraft:emerald_block", s.stateAt(9, 0, 3));
        assertEquals(4, nonAir(s).size());
    }

    @Test
    public void canonicalStateSortsProperties() {
        assertEquals("minecraft:oak_door[facing=north,half=lower]", Schematic.canonical("oak_door[half=lower,facing=north]"));
        assertEquals("minecraft:stone", Schematic.canonical("minecraft:stone[]"));
    }

    @Test(expected = java.io.IOException.class)
    public void unknownFormatIsAnError() throws Exception {
        SchematicReaders.read("x.txt", new java.io.ByteArrayInputStream("hello".getBytes()));
    }
}
