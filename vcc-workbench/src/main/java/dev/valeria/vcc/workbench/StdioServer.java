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

    /** Each request runs on its own thread, so a slow build or an open Allow window never blocks emergency_stop. */
    public static void run(BufferedReader in, PrintStream out, McpProtocol protocol) {
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "vcc-workbench-request");
            t.setDaemon(true);
            return t;
        });
        Object lock = new Object();
        String line;
        try {
            while ((line = in.readLine()) != null) {
                if (line.isBlank()) continue;
                JsonElement parsed;
                try {
                    parsed = JsonParser.parseString(line);
                } catch (RuntimeException e) {
                    synchronized (lock) { out.println(error(JsonNull.INSTANCE, -32700, "Parse error")); }
                    continue;
                }
                if (!parsed.isJsonObject()) {
                    synchronized (lock) { out.println(error(JsonNull.INSTANCE, -32600, "Invalid request")); }
                    continue;
                }
                JsonObject message = parsed.getAsJsonObject();
                pool.submit(() -> {
                    String reply;
                    try {
                        reply = protocol.handle(message).map(JsonObject::toString).orElse(null);
                    } catch (RuntimeException e) {
                        JsonElement id = message.get("id");
                        reply = id == null ? null : error(id, -32603, "Internal error: " + Redactor.redact(String.valueOf(e.getMessage()))).toString();
                    }
                    if (reply != null) synchronized (lock) { out.println(reply); }
                });
            }
        } catch (IOException e) {
            System.err.println("[vcc-workbench] stdin closed: " + e.getMessage());
        }
        // stdin closed: let running requests answer, up to a build's limit.
        pool.shutdown();
        try {
            pool.awaitTermination(WorkbenchTools.BUILD_LIMIT.toMinutes() + 1, java.util.concurrent.TimeUnit.MINUTES);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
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
