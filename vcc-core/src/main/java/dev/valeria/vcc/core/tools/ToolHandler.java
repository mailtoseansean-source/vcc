package dev.valeria.vcc.core.tools;

import com.google.gson.JsonObject;

@FunctionalInterface
public interface ToolHandler {
    ToolResult call(JsonObject args) throws Exception;
}
