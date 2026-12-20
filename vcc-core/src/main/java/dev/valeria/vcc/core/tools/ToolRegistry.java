package dev.valeria.vcc.core.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Tools in registration order. Handler exceptions become error results, never escape. */
public final class ToolRegistry {
    private record Entry(ToolDefinition def, ToolHandler handler) {}

    private final Map<String, Entry> tools = new LinkedHashMap<>();

    public synchronized void register(ToolDefinition def, ToolHandler handler) {
        if (tools.containsKey(def.name())) throw new IllegalArgumentException("Tool already registered: " + def.name());
        tools.put(def.name(), new Entry(def, handler));
    }

    public synchronized JsonArray listJson() {
        JsonArray a = new JsonArray();
        for (Entry e : tools.values()) a.add(e.def().toJson());
        return a;
    }

    public synchronized Optional<ToolDefinition> definition(String name) {
        Entry e = tools.get(name);
        return e == null ? Optional.empty() : Optional.of(e.def());
    }

    public ToolResult call(String name, JsonObject args) throws UnknownToolException {
        Entry e;
        synchronized (this) {
            e = tools.get(name);
        }
        if (e == null) throw new UnknownToolException(name);
        try {
            ToolResult r = e.handler().call(args == null ? new JsonObject() : args);
            return r == null ? ToolResult.error("Tool returned nothing") : r;
        } catch (Exception ex) {
            String msg = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            return ToolResult.error(msg);
        }
    }
}
