package dev.valeria.vcc.core.world;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Block states in y, z, x loop order (y outermost) as a palette plus indices. */
public final class PaletteEncoder {
    private final Map<String, Integer> palette = new LinkedHashMap<>();
    private final List<Integer> indices = new ArrayList<>();

    public void add(String blockState) {
        indices.add(palette.computeIfAbsent(blockState, k -> palette.size()));
    }

    public JsonObject toJson(Box b) {
        if (indices.size() != b.volume())
            throw new IllegalStateException("Got " + indices.size() + " blocks for a box of " + b.volume());
        JsonObject o = new JsonObject();
        JsonArray box = new JsonArray();
        for (int v : new int[]{b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()}) box.add(v);
        o.add("box", box);
        o.addProperty("order", "y,z,x");
        JsonArray pal = new JsonArray();
        palette.keySet().forEach(pal::add);
        o.add("palette", pal);
        JsonArray idx = new JsonArray();
        indices.forEach(idx::add);
        o.add("indices", idx);
        return o;
    }
}
