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
        String[] lines = bytes.toString(StandardCharsets.UTF_8).trim().split("\n");
        assertEquals(4, lines.length);
        assertTrue(lines[0].contains("vcc-workbench"));
        JsonObject parseError = JsonParser.parseString(lines[1]).getAsJsonObject();
        assertEquals(-32700, parseError.getAsJsonObject("error").get("code").getAsInt());
        assertTrue(lines[2].contains("ping_tool"));
        assertTrue(lines[3].contains("pong"));
    }
}
