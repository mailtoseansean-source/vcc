package dev.valeria.vcc.core.nbt;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.List;

import static org.junit.Assert.*;

public class NbtTest {
    private static Nbt.Root fixture() throws Exception {
        try (InputStream in = NbtTest.class.getResourceAsStream("/fixtures/all_tags.nbt")) {
            assertNotNull("fixture missing", in);
            return Nbt.read(in);
        }
    }

    @Test
    public void readsEveryTagTypeFromNbtlib() throws Exception {
        Nbt.Root r = fixture();
        assertEquals("root", r.name());
        NbtCompound c = r.tag();
        assertEquals((byte) -5, c.getByte("byte"));
        assertEquals((short) 1234, c.getShort("short"));
        assertEquals(-123456, c.getInt("int"));
        assertEquals(9007199254740993L, c.getLong("long"));
        assertEquals(1.5f, c.getFloat("float"), 0);
        assertEquals(-2.25, c.getDouble("double"), 0);
        assertEquals("héllo §6 wörld", c.getString("string"));
        assertArrayEquals(new byte[]{1, -2, 3}, c.getByteArray("bytes"));
        assertArrayEquals(new int[]{7, -8}, c.getIntArray("ints"));
        assertArrayEquals(new long[]{1, -1, 1L << 62}, c.getLongArray("longs"));
        assertEquals(List.of(1, 2, 3), c.getList("list").values());
        assertEquals(0, c.getList("empty").size());
        assertEquals(1, c.getList("compounds").compound(0).getInt("a"));
        assertEquals("x", c.getList("compounds").compound(1).getString("b"));
        assertEquals((short) 7, c.getCompound("nested").getCompound("deep").getShort("v"));
    }

    @Test
    public void roundTripsGzipAndRaw() throws Exception {
        NbtCompound c = fixture().tag();
        for (boolean gzip : new boolean[]{true, false}) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            Nbt.write(out, "again", c, gzip);
            Nbt.Root back = Nbt.read(new ByteArrayInputStream(out.toByteArray()));
            assertEquals("again", back.name());
            assertEquals(c, back.tag());
        }
    }

    @Test
    public void missingKeysHaveDefaults() throws Exception {
        NbtCompound c = fixture().tag();
        assertEquals(0, c.getInt("nope"));
        assertEquals("", c.getString("nope"));
        assertFalse(c.contains("nope"));
        assertEquals(0, c.getList("nope").size());
        assertTrue(c.getCompound("nope").isEmpty());
    }

    // Review 7: a tiny gzip file must not be able to exhaust memory.
    @Test
    public void hugeListOfEmptyCompoundsIsRejectedQuickly() throws Exception {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.io.DataOutputStream d = new java.io.DataOutputStream(new java.util.zip.GZIPOutputStream(bytes))) {
            d.writeByte(Nbt.COMPOUND);
            d.writeUTF("");
            d.writeByte(Nbt.LIST);
            d.writeUTF("bomb");
            d.writeByte(Nbt.COMPOUND);
            d.writeInt(60_000_000);
            byte[] zeros = new byte[1 << 20];
            for (int i = 0; i < 58; i++) d.write(zeros);
        }
        long start = System.nanoTime();
        try {
            Nbt.read(new ByteArrayInputStream(bytes.toByteArray()));
            fail("expected the size budget to stop it");
        } catch (java.io.IOException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("too large"));
        }
        assertTrue("took too long", System.nanoTime() - start < 5_000_000_000L);
    }
}
