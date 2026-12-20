package dev.valeria.vcc.core.nbt;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Minimal NBT reader and writer (Java edition, big-endian). Gzip is detected on read. */
public final class Nbt {
    public static final int END = 0, BYTE = 1, SHORT = 2, INT = 3, LONG = 4, FLOAT = 5, DOUBLE = 6, BYTE_ARRAY = 7,
            STRING = 8, LIST = 9, COMPOUND = 10, INT_ARRAY = 11, LONG_ARRAY = 12;
    private static final int MAX_DEPTH = 512;
    private static final int MAX_ARRAY = 64 * 1024 * 1024;
    /** Rough memory budget for one file, charged before allocating, like vanilla's NbtAccounter. */
    static final long MAX_BYTES = 256L * 1024 * 1024;

    /** Counts the memory a file will take as it is read. */
    private static final class Budget {
        long used;

        void charge(long bytes) throws IOException {
            used += bytes;
            if (used > MAX_BYTES) throw new IOException("NBT data too large (over " + (MAX_BYTES >> 20) + " MB in memory)");
        }
    }

    /** Smallest memory one element of a list of this type takes. */
    private static long elementCost(int type) {
        return switch (type) {
            case BYTE, SHORT, INT, FLOAT -> 16;
            case LONG, DOUBLE -> 24;
            case STRING -> 40;
            case LIST, COMPOUND -> 48;
            default -> 32;
        };
    }

    public record Root(String name, NbtCompound tag) {}

    private Nbt() {}

    public static Root read(InputStream raw) throws IOException {
        BufferedInputStream in = new BufferedInputStream(raw);
        in.mark(2);
        int b1 = in.read(), b2 = in.read();
        in.reset();
        InputStream src = (b1 == 0x1f && b2 == 0x8b) ? new GZIPInputStream(in) : in;
        DataInputStream d = new DataInputStream(src);
        int type = d.readUnsignedByte();
        if (type != COMPOUND) throw new IOException("Not an NBT file (root tag type " + type + ")");
        String name = d.readUTF();
        return new Root(name, (NbtCompound) readPayload(d, COMPOUND, 0, new Budget()));
    }

    public static void write(OutputStream raw, String rootName, NbtCompound tag, boolean gzip) throws IOException {
        OutputStream target = gzip ? new GZIPOutputStream(raw) : raw;
        DataOutputStream d = new DataOutputStream(target);
        d.writeByte(COMPOUND);
        d.writeUTF(rootName);
        writePayload(d, tag);
        d.flush();
        if (gzip) ((GZIPOutputStream) target).finish();
    }

    static int typeOf(Object v) {
        if (v instanceof Byte) return BYTE;
        if (v instanceof Short) return SHORT;
        if (v instanceof Integer) return INT;
        if (v instanceof Long) return LONG;
        if (v instanceof Float) return FLOAT;
        if (v instanceof Double) return DOUBLE;
        if (v instanceof byte[]) return BYTE_ARRAY;
        if (v instanceof String) return STRING;
        if (v instanceof NbtList) return LIST;
        if (v instanceof NbtCompound) return COMPOUND;
        if (v instanceof int[]) return INT_ARRAY;
        if (v instanceof long[]) return LONG_ARRAY;
        throw new IllegalArgumentException("Not an NBT value: " + (v == null ? "null" : v.getClass().getName()));
    }

    private static int arrayLength(DataInputStream d) throws IOException {
        int n = d.readInt();
        if (n < 0 || n > MAX_ARRAY) throw new IOException("Bad NBT array length " + n);
        return n;
    }

    private static Object readPayload(DataInputStream d, int type, int depth, Budget budget) throws IOException {
        if (depth > MAX_DEPTH) throw new IOException("NBT nested too deeply");
        budget.charge(16);
        switch (type) {
            case BYTE: return d.readByte();
            case SHORT: return d.readShort();
            case INT: return d.readInt();
            case LONG: return d.readLong();
            case FLOAT: return d.readFloat();
            case DOUBLE: return d.readDouble();
            case BYTE_ARRAY: {
                int n = arrayLength(d);
                budget.charge(n);
                byte[] a = new byte[n];
                d.readFully(a);
                return a;
            }
            case STRING: {
                String str = d.readUTF();
                budget.charge(28L + 2L * str.length());
                return str;
            }
            case LIST: {
                int elem = d.readUnsignedByte();
                int n = arrayLength(d);
                budget.charge(n * elementCost(elem));
                NbtList list = new NbtList(n == 0 && elem == END ? END : elem);
                for (int i = 0; i < n; i++) list.add(readPayload(d, elem, depth + 1, budget));
                return list;
            }
            case COMPOUND: {
                NbtCompound c = new NbtCompound();
                while (true) {
                    int t = d.readUnsignedByte();
                    if (t == END) return c;
                    String key = d.readUTF();
                    budget.charge(32L + 2L * key.length());
                    c.put(key, readPayload(d, t, depth + 1, budget));
                }
            }
            case INT_ARRAY: {
                int n = arrayLength(d);
                budget.charge(4L * n);
                int[] a = new int[n];
                for (int i = 0; i < a.length; i++) a[i] = d.readInt();
                return a;
            }
            case LONG_ARRAY: {
                int n = arrayLength(d);
                budget.charge(8L * n);
                long[] a = new long[n];
                for (int i = 0; i < a.length; i++) a[i] = d.readLong();
                return a;
            }
            default: throw new IOException("Unknown NBT tag type " + type);
        }
    }

    private static void writePayload(DataOutputStream d, Object v) throws IOException {
        switch (typeOf(v)) {
            case BYTE -> d.writeByte((Byte) v);
            case SHORT -> d.writeShort((Short) v);
            case INT -> d.writeInt((Integer) v);
            case LONG -> d.writeLong((Long) v);
            case FLOAT -> d.writeFloat((Float) v);
            case DOUBLE -> d.writeDouble((Double) v);
            case BYTE_ARRAY -> {
                byte[] a = (byte[]) v;
                d.writeInt(a.length);
                d.write(a);
            }
            case STRING -> d.writeUTF((String) v);
            case LIST -> {
                NbtList l = (NbtList) v;
                d.writeByte(l.size() == 0 ? END : l.elementType());
                d.writeInt(l.size());
                for (Object o : l.values()) writePayload(d, o);
            }
            case COMPOUND -> {
                for (Map.Entry<String, Object> e : ((NbtCompound) v).entries()) {
                    d.writeByte(typeOf(e.getValue()));
                    d.writeUTF(e.getKey());
                    writePayload(d, e.getValue());
                }
                d.writeByte(END);
            }
            case INT_ARRAY -> {
                int[] a = (int[]) v;
                d.writeInt(a.length);
                for (int x : a) d.writeInt(x);
            }
            case LONG_ARRAY -> {
                long[] a = (long[]) v;
                d.writeInt(a.length);
                for (long x : a) d.writeLong(x);
            }
            default -> throw new IOException("unreachable");
        }
    }

    /** Deep equality that compares arrays by content. */
    static boolean valueEquals(Object a, Object b) {
        if (a instanceof byte[] x && b instanceof byte[] y) return java.util.Arrays.equals(x, y);
        if (a instanceof int[] x && b instanceof int[] y) return java.util.Arrays.equals(x, y);
        if (a instanceof long[] x && b instanceof long[] y) return java.util.Arrays.equals(x, y);
        return java.util.Objects.equals(a, b);
    }

    static int valueHash(Object a) {
        if (a instanceof byte[] x) return java.util.Arrays.hashCode(x);
        if (a instanceof int[] x) return java.util.Arrays.hashCode(x);
        if (a instanceof long[] x) return java.util.Arrays.hashCode(x);
        return java.util.Objects.hashCode(a);
    }
}
