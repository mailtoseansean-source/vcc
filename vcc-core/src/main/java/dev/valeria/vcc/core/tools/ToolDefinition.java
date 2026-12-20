package dev.valeria.vcc.core.tools;

import com.google.gson.JsonObject;

/** What Claude sees about one tool. {@code destructive} tools change the world. */
public record ToolDefinition(String name, String description, JsonObject inputSchema, boolean readOnly, boolean destructive) {
    public JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("name", name);
        o.addProperty("description", description);
        o.add("inputSchema", inputSchema.deepCopy());
        JsonObject ann = new JsonObject();
        ann.addProperty("readOnlyHint", readOnly);
        ann.addProperty("destructiveHint", destructive);
        o.add("annotations", ann);
        return o;
    }
}
