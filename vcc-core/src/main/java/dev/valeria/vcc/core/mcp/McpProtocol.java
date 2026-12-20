package dev.valeria.vcc.core.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.valeria.vcc.core.tools.ToolRegistry;
import dev.valeria.vcc.core.tools.ToolResult;
import dev.valeria.vcc.core.tools.UnknownToolException;

import java.util.List;
import java.util.Optional;

/**
 * Handles MCP JSON-RPC messages for both protocol eras.
 * Legacy (2025-xx): the client calls {@code initialize} first.
 * Modern (2026-07-28): stateless; each request carries its version in {@code params._meta}.
 */
public final class McpProtocol {
    public static final List<String> LEGACY_VERSIONS = List.of("2025-11-25", "2025-06-18", "2025-03-26");
    public static final String MODERN_VERSION = "2026-07-28";
    public static final String META_VERSION = "io.modelcontextprotocol/protocolVersion";
    public static final String META_SERVER_INFO = "io.modelcontextprotocol/serverInfo";

    private final ToolRegistry registry;
    private final SafetyGate gate;
    private final String serverName;
    private final String serverVersion;
    private final String instructions;

    public McpProtocol(ToolRegistry registry, SafetyGate gate, String serverName, String serverVersion, String instructions) {
        this.registry = registry;
        this.gate = gate;
        this.serverName = serverName;
        this.serverVersion = serverVersion;
        this.instructions = instructions;
    }

    public static List<String> allVersions() {
        return java.util.stream.Stream.concat(java.util.stream.Stream.of(MODERN_VERSION), LEGACY_VERSIONS.stream()).toList();
    }

    /** The protocol version named in {@code params._meta}, or null for a legacy-style message. */
    public static String metaVersion(JsonObject message) {
        JsonObject params = message.has("params") && message.get("params").isJsonObject() ? message.getAsJsonObject("params") : null;
        if (params == null || !params.has("_meta") || !params.get("_meta").isJsonObject()) return null;
        JsonObject meta = params.getAsJsonObject("_meta");
        return meta.has(META_VERSION) && meta.get(META_VERSION).isJsonPrimitive() ? meta.get(META_VERSION).getAsString() : null;
    }

    /** Returns the response, or empty for a notification. */
    public Optional<JsonObject> handle(JsonObject message) {
        JsonElement id = message.get("id");
        boolean isRequest = id != null && !id.isJsonNull();
        if (!message.has("method") || !message.get("method").isJsonPrimitive()) {
            if (!isRequest) return Optional.empty();
            return Optional.of(McpErrors.error(id, McpErrors.INVALID_REQUEST, "Missing method", null));
        }
        String method = message.get("method").getAsString();
        if (!isRequest) return Optional.empty(); // notifications: nothing to send back

        String version = metaVersion(message);
        boolean modern = version != null;
        if (modern && !allVersions().contains(version)) {
            JsonObject data = new JsonObject();
            JsonArray supported = new JsonArray();
            allVersions().forEach(supported::add);
            data.add("supported", supported);
            data.addProperty("requested", version);
            return Optional.of(McpErrors.error(id, McpErrors.UNSUPPORTED_PROTOCOL_VERSION, "Unsupported protocol version", data));
        }

        JsonObject params = message.has("params") && message.get("params").isJsonObject() ? message.getAsJsonObject("params") : new JsonObject();
        JsonObject result;
        switch (method) {
            case "initialize" -> result = initialize(params);
            case "server/discover" -> {
                result = discover();
                modern = true;
            }
            case "ping" -> result = new JsonObject();
            case "tools/list" -> {
                result = new JsonObject();
                result.add("tools", registry.listJson());
                if (modern) {
                    result.addProperty("ttlMs", 0);
                    result.addProperty("cacheScope", "private");
                }
            }
            case "tools/call" -> {
                Optional<JsonObject> r = callTool(id, params);
                if (r.isPresent() && r.get().has("error")) return r;
                result = r.orElseThrow().getAsJsonObject("result");
            }
            default -> {
                return Optional.of(McpErrors.error(id, McpErrors.METHOD_NOT_FOUND, "Method not found: " + method, null));
            }
        }
        if (modern) {
            result.addProperty("resultType", "complete");
            JsonObject meta = result.has("_meta") ? result.getAsJsonObject("_meta") : new JsonObject();
            meta.add(META_SERVER_INFO, serverInfo());
            result.add("_meta", meta);
        }
        JsonObject response = new JsonObject();
        response.addProperty("jsonrpc", "2.0");
        response.add("id", id);
        response.add("result", result);
        return Optional.of(response);
    }

    private JsonObject serverInfo() {
        JsonObject info = new JsonObject();
        info.addProperty("name", serverName);
        info.addProperty("version", serverVersion);
        return info;
    }

    private JsonObject capabilities() {
        JsonObject tools = new JsonObject();
        tools.addProperty("listChanged", false);
        JsonObject caps = new JsonObject();
        caps.add("tools", tools);
        return caps;
    }

    private JsonObject initialize(JsonObject params) {
        String asked = params.has("protocolVersion") && params.get("protocolVersion").isJsonPrimitive()
                ? params.get("protocolVersion").getAsString() : null;
        String chosen = asked != null && LEGACY_VERSIONS.contains(asked) ? asked : LEGACY_VERSIONS.get(0);
        JsonObject r = new JsonObject();
        r.addProperty("protocolVersion", chosen);
        r.add("capabilities", capabilities());
        r.add("serverInfo", serverInfo());
        if (instructions != null) r.addProperty("instructions", instructions);
        return r;
    }

    private JsonObject discover() {
        JsonObject r = new JsonObject();
        JsonArray versions = new JsonArray();
        allVersions().forEach(versions::add);
        r.add("supportedVersions", versions);
        r.add("capabilities", capabilities());
        if (instructions != null) r.addProperty("instructions", instructions);
        r.addProperty("ttlMs", 60_000);
        r.addProperty("cacheScope", "private");
        return r;
    }

    /** Returns a full response holding either {@code result} or {@code error}. */
    private Optional<JsonObject> callTool(JsonElement id, JsonObject params) {
        if (!params.has("name") || !params.get("name").isJsonPrimitive()) {
            return Optional.of(McpErrors.error(id, McpErrors.INVALID_PARAMS, "tools/call needs a tool name", null));
        }
        String name = params.get("name").getAsString();
        JsonObject args = params.has("arguments") && params.get("arguments").isJsonObject() ? params.getAsJsonObject("arguments") : new JsonObject();
        if (registry.definition(name).isEmpty()) {
            return Optional.of(McpErrors.error(id, McpErrors.INVALID_PARAMS, "Unknown tool: " + name, null));
        }
        ToolResult tr;
        Optional<String> blocked = gate.blockReason();
        if (blocked.isPresent()) {
            tr = ToolResult.error(blocked.get());
        } else {
            try {
                tr = registry.call(name, args);
            } catch (UnknownToolException e) {
                return Optional.of(McpErrors.error(id, McpErrors.INVALID_PARAMS, e.getMessage(), null));
            }
        }
        JsonObject wrap = new JsonObject();
        wrap.add("result", tr.toJson());
        return Optional.of(wrap);
    }
}
