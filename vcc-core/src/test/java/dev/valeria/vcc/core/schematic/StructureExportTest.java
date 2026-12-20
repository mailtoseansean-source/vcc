package dev.valeria.vcc.core.schematic;

import dev.valeria.vcc.core.edit.Pieces;
import dev.valeria.vcc.core.nbt.NbtCompound;
import dev.valeria.vcc.core.nbt.NbtList;
import org.junit.Test;

import static org.junit.Assert.*;

public class StructureExportTest {
    @Test
    public void exportsOnlyNonAirByDefaultWithBlockEntities() throws Exception {
        Schematic s = SchematicReadersTest.load("tiny_v3.schem");
        NbtCompound st = StructureExport.piece(s, new Pieces.Piece(0, 0, 0, 7, 5, 6), false);
        assertEquals(4671, st.getInt("DataVersion"));
        NbtList size = st.getList("size");
        assertEquals(7, size.get(0));
        assertEquals(5, size.get(1));
        assertEquals(6, size.get(2));
        assertEquals(97, st.getList("blocks").size());
        NbtList palette = st.getList("palette");
        for (int i = 0; i < palette.size(); i++) assertNotEquals("minecraft:air", palette.compound(i).getString("Name"));
        int withNbt = 0;
        for (int i = 0; i < st.getList("blocks").size(); i++) {
            NbtCompound b = st.getList("blocks").compound(i);
            if (b.contains("nbt")) {
                withNbt++;
                assertEquals("minecraft:chest", b.getCompound("nbt").getString("id"));
                assertEquals(1, b.getList("pos").get(0));
            }
        }
        assertEquals(1, withNbt);
        assertEquals(0, st.getList("entities").size());
    }

    @Test
    public void includeAirWritesEveryBlockAndPieceOffsetsAreLocal() throws Exception {
        Schematic s = SchematicReadersTest.load("tiny.schem");
        NbtCompound all = StructureExport.piece(s, new Pieces.Piece(0, 0, 0, 7, 5, 6), true);
        assertEquals(7 * 5 * 6, all.getList("blocks").size());
        NbtCompound part = StructureExport.piece(s, new Pieces.Piece(3, 1, 0, 2, 2, 1), false);
        // the door's two halves sit at x=3, y=1..2, z=0 -> local 0,0..1,0
        assertEquals(4, part.getList("blocks").size()); // door x2 + cobblestone x2 at x=4
        NbtCompound first = part.getList("blocks").compound(0);
        NbtList pos = first.getList("pos");
        assertTrue(((Integer) pos.get(0)) < 2 && ((Integer) pos.get(1)) < 2 && ((Integer) pos.get(2)) == 0);
    }

    @Test
    public void paletteEntriesSplitNameAndProperties() throws Exception {
        NbtCompound e = StructureExport.paletteEntry("minecraft:oak_door[facing=north,half=lower]");
        assertEquals("minecraft:oak_door", e.getString("Name"));
        assertEquals("north", e.getCompound("Properties").getString("facing"));
        assertFalse(StructureExport.paletteEntry("minecraft:stone").contains("Properties"));
    }
}
