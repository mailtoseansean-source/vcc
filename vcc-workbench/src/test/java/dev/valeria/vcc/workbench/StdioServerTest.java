package dev.valeria.vcc.workbench;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.valeria.vcc.core.mcp.McpProtocol;
import dev.valeria.vcc.core.tools.ToolDefinition;
import dev.valeria.vcc.core.tools.ToolRegistry;
import dev.valeria.vcc.core.tools.ToolResult;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.junit.Assert.*;

public class StdioServerTest {
    @Test(timeout = 20000) public void aSlowCallDoesNotBlockTheNextOne() {
        ToolRegistry reg = new ToolRegistry();
        JsonObject schema = JsonParser.parseString("{\"type\":\"object\"}").getAsJsonObject();
        reg.register(new ToolDefinition("slow", "test", schema, true, false), a -> { Thread.sleep(3000); return ToolResult.text("slow done"); });
        reg.register(new ToolDefinition("fast", "test", schema, true, false), a -> ToolResult.text("fast done"));
        McpProtocol protocol = new McpProtocol(reg, Optional::empty, "vcc-workbench", "test", "hi");
        String input = String.join("\n",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"slow\",\"arguments\":{}}}",
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{\"name\":\"fast\",\"arguments\":{}}}");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        StdioServer.run(new BufferedReader(new StringReader(input)), new PrintStream(bytes, true, StandardCharsets.UTF_8), protocol);
        String[] lines = bytes.toString(StandardCharsets.UTF_8).trim().split("\n");
        assertEquals(2, lines.length);
        assertTrue(lines[0], lines[0].contains("fast done"));
        assertTrue(lines[1], lines[1].contains("slow done"));
    }

    @Test public void answersInitializeListAndCallAndSurvivesGarbage() {
        ToolRegistry reg = new ToolRegistry();
        reg.register(new ToolDefinition("ping_tool", "test", JsonParser.parseString("{\"type\":\"object\"}").getAsJsonObject(), true, false),
                a -> ToolResult.text("pong"));
        McpProtocol protocol = new McpProtocol(reg, Optional::empty, "vcc-workbench", "test", "hi");
        String input = String.join("\n",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\"}}",
                "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}",
                "this is not json",
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}",
                "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"ping_tool\",\"arguments\":{}}}");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        StdioServer.run(new BufferedReader(new StringReader(input)), new PrintStream(bytes, true, StandardCharsets.UTF_8), protocol);
        // Requests run in parallel, so answers can arrive in any order: match them by id.
        java.util.Map<String, String> byId = new java.util.HashMap<>();
        for (String l : bytes.toString(StandardCharsets.UTF_8).trim().split("\n")) {
            byId.put(JsonParser.parseString(l).getAsJsonObject().get("id").toString(), l);
        }
        assertEquals(4, byId.size());
        assertTrue(byId.get("1").contains("vcc-workbench"));
        assertEquals(-32700, JsonParser.parseString(byId.get("null")).getAsJsonObject().getAsJsonObject("error").get("code").getAsInt());
        assertTrue(byId.get("2").contains("ping_tool"));
        assertTrue(byId.get("3").contains("pong"));
    }
}
