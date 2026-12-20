package dev.valeria.vcc.workbench;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.valeria.vcc.core.mcp.McpProtocol;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintStream;

/** Reads one JSON-RPC message per line on stdin, writes one response per line on stdout. */
public final class StdioServer {
    private StdioServer() {}

    public static void run(BufferedReader in, PrintStream out, McpProtocol protocol) {
        String line;
        try {
            while ((line = in.readLine()) != null) {
                if (line.isBlank()) continue;
                JsonElement parsed;
                try {
                    parsed = JsonParser.parseString(line);
                } catch (RuntimeException e) {
                    out.println(error(JsonNull.INSTANCE, -32700, "Parse error"));
                    continue;
                }
                if (!parsed.isJsonObject()) {
                    out.println(error(JsonNull.INSTANCE, -32600, "Invalid request"));
                    continue;
                }
                try {
                    protocol.handle(parsed.getAsJsonObject()).ifPresent(out::println);
                } catch (RuntimeException e) {
                    JsonElement id = parsed.getAsJsonObject().get("id");
                    if (id != null) out.println(error(id, -32603, "Internal error: " + Redactor.redact(String.valueOf(e.getMessage()))));
                }
            }
        } catch (IOException e) {
            System.err.println("[vcc-workbench] stdin closed: " + e.getMessage());
        }
    }

    private static JsonObject error(JsonElement id, int code, String message) {
        JsonObject err = new JsonObject();
        err.addProperty("code", code);
        err.addProperty("message", message);
        JsonObject o = new JsonObject();
        o.addProperty("jsonrpc", "2.0");
        o.add("id", id);
        o.add("error", err);
        return o;
    }
}
