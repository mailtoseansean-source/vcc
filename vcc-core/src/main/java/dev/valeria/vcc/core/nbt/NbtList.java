package dev.valeria.vcc.core.nbt;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** An NBT list: one element type, any number of values. */
public final class NbtList {
    private int elementType;
    private final List<Object> values = new ArrayList<>();

    public NbtList(int elementType) {
        this.elementType = elementType;
    }

    public int elementType() { return elementType; }
    public int size() { return values.size(); }
    public List<Object> values() { return Collections.unmodifiableList(values); }
    public Object get(int i) { return values.get(i); }
    public NbtCompound compound(int i) { return values.get(i) instanceof NbtCompound c ? c : new NbtCompound(); }

    public NbtList add(Object v) {
        int t = Nbt.typeOf(v);
        if (values.isEmpty() && elementType == Nbt.END) elementType = t;
        if (t != elementType) throw new IllegalArgumentException("List holds type " + elementType + ", got " + t);
        values.add(v);
        return this;
    }

    static Object copyValue(Object v) {
        if (v instanceof NbtCompound c) return c.copy();
        if (v instanceof NbtList l) {
            NbtList n = new NbtList(l.elementType);
            for (Object o : l.values) n.values.add(copyValue(o));
            return n;
        }
        if (v instanceof byte[] a) return a.clone();
        if (v instanceof int[] a) return a.clone();
        if (v instanceof long[] a) return a.clone();
        return v;
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof NbtList other) || other.values.size() != values.size()) return false;
        if (!values.isEmpty() && other.elementType != elementType) return false;
        for (int i = 0; i < values.size(); i++) if (!Nbt.valueEquals(values.get(i), other.values.get(i))) return false;
        return true;
    }

    @Override
    public int hashCode() {
        int h = 1;
        for (Object v : values) h = 31 * h + Nbt.valueHash(v);
        return h;
    }
}
