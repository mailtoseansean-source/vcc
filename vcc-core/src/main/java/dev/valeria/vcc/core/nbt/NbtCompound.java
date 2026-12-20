package dev.valeria.vcc.core.nbt;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** An NBT compound. Getters return a default (0, "", empty) when the key is missing or has another type. */
public final class NbtCompound {
    private final Map<String, Object> map = new LinkedHashMap<>();

    public NbtCompound put(String key, Object value) {
        Nbt.typeOf(value); // validates
        map.put(key, value);
        return this;
    }

    public NbtCompound putByte(String k, int v) { return put(k, (byte) v); }
    public NbtCompound putShort(String k, int v) { return put(k, (short) v); }
    public NbtCompound putInt(String k, int v) { return put(k, v); }
    public NbtCompound putLong(String k, long v) { return put(k, v); }
    public NbtCompound putString(String k, String v) { return put(k, v); }

    public Object get(String key) { return map.get(key); }
    public boolean contains(String key) { return map.containsKey(key); }
    public boolean isEmpty() { return map.isEmpty(); }
    public Set<String> keys() { return map.keySet(); }
    public Collection<Map.Entry<String, Object>> entries() { return map.entrySet(); }
    public void remove(String key) { map.remove(key); }

    private Number num(String k) { return map.get(k) instanceof Number n ? n : 0; }
    public byte getByte(String k) { return num(k).byteValue(); }
    public short getShort(String k) { return num(k).shortValue(); }
    public int getInt(String k) { return num(k).intValue(); }
    public long getLong(String k) { return num(k).longValue(); }
    public float getFloat(String k) { return num(k).floatValue(); }
    public double getDouble(String k) { return num(k).doubleValue(); }
    public String getString(String k) { return map.get(k) instanceof String s ? s : ""; }
    public byte[] getByteArray(String k) { return map.get(k) instanceof byte[] a ? a : new byte[0]; }
    public int[] getIntArray(String k) { return map.get(k) instanceof int[] a ? a : new int[0]; }
    public long[] getLongArray(String k) { return map.get(k) instanceof long[] a ? a : new long[0]; }
    public NbtList getList(String k) { return map.get(k) instanceof NbtList l ? l : new NbtList(Nbt.END); }
    public NbtCompound getCompound(String k) { return map.get(k) instanceof NbtCompound c ? c : new NbtCompound(); }

    /** A deep copy. */
    public NbtCompound copy() {
        NbtCompound c = new NbtCompound();
        for (Map.Entry<String, Object> e : map.entrySet()) c.map.put(e.getKey(), NbtList.copyValue(e.getValue()));
        return c;
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof NbtCompound other) || other.map.size() != map.size()) return false;
        for (Map.Entry<String, Object> e : map.entrySet()) {
            if (!other.map.containsKey(e.getKey()) || !Nbt.valueEquals(e.getValue(), other.map.get(e.getKey()))) return false;
        }
        return true;
    }

    @Override
    public int hashCode() {
        int h = 0;
        for (Map.Entry<String, Object> e : map.entrySet()) h += e.getKey().hashCode() ^ Nbt.valueHash(e.getValue());
        return h;
    }

    @Override
    public String toString() {
        return "NbtCompound" + map.keySet();
    }
}
