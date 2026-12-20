package dev.valeria.vcc.core.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.valeria.vcc.core.tools.ToolDefinition;
import dev.valeria.vcc.core.tools.ToolRegistry;
import dev.valeria.vcc.core.tools.ToolResult;
import org.junit.Before;
import org.junit.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.Assert.*;

public class McpProtocolTest {
    private ToolRegistry registry;
    private String stopReason;
    private McpProtocol mcp;

    @Before
    public void setUp() {
        registry = new ToolRegistry();
        JsonObject schema = JsonParser.parseString("{\"type\":\"object\"}").getAsJsonObject();
        registry.register(new ToolDefinition("echo", "Echo", schema, true, false), args -> ToolResult.text("echo:" + args));
        stopReason = null;
        mcp = new McpProtocol(registry, () -> Optional.ofNullable(stopReason), "vcc-fabric-client", "0.1.0", "Use vcc_status first.");
    }

    private static JsonObject msg(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private JsonObject call(String json) {
        return mcp.handle(msg(json)).orElseThrow();
    }

    private static String modernMeta(String version) {
        return "\"_meta\":{\"io.modelcontextprotocol/protocolVersion\":\"" + version + "\"}";
    }

    @Test
    public void initializeEchoesSupportedLegacyVersion() {
        JsonObject r = call("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{},\"clientInfo\":{\"name\":\"t\",\"version\":\"1\"}}}");
        assertEquals("2.0", r.get("jsonrpc").getAsString());
        assertEquals(1, r.get("id").getAsInt());
        JsonObject res = r.getAsJsonObject("result");
        assertEquals("2025-06-18", res.get("protocolVersion").getAsString());
        assertTrue(res.getAsJsonObject("capabilities").has("tools"));
        assertEquals("vcc-fabric-client", res.getAsJsonObject("serverInfo").get("name").getAsString());
        assertEquals("0.1.0", res.getAsJsonObject("serverInfo").get("version").getAsString());
        assertEquals("Use vcc_status first.", res.get("instructions").getAsString());
    }

    @Test
    public void initializeUnknownVersionGetsLatestLegacy() {
        JsonObject r = call("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"1999-01-01\"}}");
        assertEquals("2025-11-25", r.getAsJsonObject("result").get("protocolVersion").getAsString());
    }

    @Test
    public void discoverListsAllVersions() {
        JsonObject r = call("{\"jsonrpc\":\"2.0\",\"id\":\"d\",\"method\":\"server/discover\",\"params\":{" + modernMeta("2026-07-28") + "}}");
        JsonObject res = r.getAsJsonObject("result");
        assertEquals("complete", res.get("resultType").getAsString());
        JsonArray v = res.getAsJsonArray("supportedVersions");
        assertEquals(JsonParser.parseString("[\"2026-07-28\",\"2025-11-25\",\"2025-06-18\",\"2025-03-26\"]"), v);
        assertTrue(res.getAsJsonObject("capabilities").has("tools"));
        assertTrue(res.has("ttlMs"));
        assertEquals("private", res.get("cacheScope").getAsString());
        assertEquals("vcc-fabric-client", res.getAsJsonObject("_meta").getAsJsonObject("io.modelcontextprotocol/serverInfo").get("name").getAsString());
    }

    @Test
    public void discoverWorksWithoutMeta() {
        JsonObject r = call("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"server/discover\",\"params\":{}}");
        assertEquals("complete", r.getAsJsonObject("result").get("resultType").getAsString());
    }

    @Test
    public void modernRequestGetsResultType() {
        JsonObject r = call("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/list\",\"params\":{" + modernMeta("2026-07-28") + "}}");
        JsonObject res = r.getAsJsonObject("result");
        assertEquals("complete", res.get("resultType").getAsString());
        assertEquals("echo", res.getAsJsonArray("tools").get(0).getAsJsonObject().get("name").getAsString());
        assertTrue(res.getAsJsonObject("_meta").has("io.modelcontextprotocol/serverInfo"));
    }

    @Test
    public void legacyToolsListHasNoResultType() {
        JsonObject res = call("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/list\"}").getAsJsonObject("result");
        assertFalse(res.has("resultType"));
        assertEquals(1, res.getAsJsonArray("tools").size());
    }

    @Test
    public void unsupportedModernVersionIsError() {
        JsonObject r = call("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/list\",\"params\":{" + modernMeta("2030-01-01") + "}}");
        JsonObject err = r.getAsJsonObject("error");
        assertEquals(-32022, err.get("code").getAsInt());
        assertEquals(JsonParser.parseString("[\"2026-07-28\",\"2025-11-25\",\"2025-06-18\",\"2025-03-26\"]"), err.getAsJsonObject("data").getAsJsonArray("supported"));
        assertEquals("2030-01-01", err.getAsJsonObject("data").get("requested").getAsString());
        assertEquals(4, r.get("id").getAsInt());
    }

    @Test
    public void notificationGetsNoResponse() {
        assertEquals(Optional.empty(), mcp.handle(msg("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}")));
    }

    @Test
    public void unknownMethodIs32601() {
        assertEquals(-32601, call("{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"resources/list\"}").getAsJsonObject("error").get("code").getAsInt());
    }

    @Test
    public void missingMethodIs32600() {
        assertEquals(-32600, call("{\"jsonrpc\":\"2.0\",\"id\":6}").getAsJsonObject("error").get("code").getAsInt());
    }

    @Test
    public void unknownToolIs32602() {
        JsonObject r = call("{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\",\"params\":{\"name\":\"nope\",\"arguments\":{}}}");
        assertEquals(-32602, r.getAsJsonObject("error").get("code").getAsInt());
    }

    @Test
    public void toolsCallRoutesArguments() {
        JsonObject res = call("{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"tools/call\",\"params\":{\"name\":\"echo\",\"arguments\":{\"a\":1}}}").getAsJsonObject("result");
        assertFalse(res.get("isError").getAsBoolean());
        assertEquals("echo:{\"a\":1}", res.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString());
    }

    @Test
    public void modernToolsCallHasResultType() {
        JsonObject res = call("{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"tools/call\",\"params\":{\"name\":\"echo\",\"arguments\":{}," + modernMeta("2026-07-28") + "}}").getAsJsonObject("result");
        assertEquals("complete", res.get("resultType").getAsString());
        assertFalse(res.get("isError").getAsBoolean());
    }

    @Test
    public void toolsCallBlockedWhenStopped() {
        stopReason = "Emergency stop is on";
        JsonObject res = call("{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"tools/call\",\"params\":{\"name\":\"echo\",\"arguments\":{}}}").getAsJsonObject("result");
        assertTrue(res.get("isError").getAsBoolean());
        assertEquals("Emergency stop is on", res.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString());
    }

    @Test
    public void pingReturnsEmptyResult() {
        JsonObject r = call("{\"jsonrpc\":\"2.0\",\"id\":10,\"method\":\"ping\"}");
        assertEquals(new JsonObject(), r.getAsJsonObject("result"));
    }

    @Test
    public void stringIdIsEchoed() {
        JsonObject r = call("{\"jsonrpc\":\"2.0\",\"id\":\"abc\",\"method\":\"ping\"}");
        assertEquals("abc", r.get("id").getAsString());
    }

    @Test
    public void versionsConstantsMatchSpec() {
        assertEquals(List.of("2025-11-25", "2025-06-18", "2025-03-26"), McpProtocol.LEGACY_VERSIONS);
        assertEquals("2026-07-28", McpProtocol.MODERN_VERSION);
    }
}
