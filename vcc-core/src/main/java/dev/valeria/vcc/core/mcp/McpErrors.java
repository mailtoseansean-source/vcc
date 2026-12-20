package dev.valeria.vcc.core.mcp;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** JSON-RPC error codes and response builders. */
public final class McpErrors {
    public static final int PARSE_ERROR = -32700;
    public static final int INVALID_REQUEST = -32600;
    public static final int METHOD_NOT_FOUND = -32601;
    public static final int INVALID_PARAMS = -32602;
    public static final int INTERNAL_ERROR = -32603;
    /** 2026-07-28 UnsupportedProtocolVersionError. HTTP status 400. */
    public static final int UNSUPPORTED_PROTOCOL_VERSION = -32022;
    /** Our own: the game is not reachable (used by the stdio bridge). */
    public static final int SERVER_UNAVAILABLE = -32000;

    private McpErrors() {}

    public static JsonObject error(JsonElement id, int code, String message, JsonElement data) {
        JsonObject err = new JsonObject();
        err.addProperty("code", code);
        err.addProperty("message", message);
        if (data != null) err.add("data", data);
        JsonObject r = new JsonObject();
        r.addProperty("jsonrpc", "2.0");
        if (id != null) r.add("id", id);
        r.add("error", err);
        return r;
    }

    /** The error code of a JSON-RPC error response, or 0 when it is not one. */
    public static int codeOf(JsonObject response) {
        if (response == null || !response.has("error") || !response.get("error").isJsonObject()) return 0;
        JsonObject e = response.getAsJsonObject("error");
        return e.has("code") ? e.get("code").getAsInt() : 0;
    }
}
