package dev.valeria.vcc.core.bridge;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.valeria.vcc.core.auth.TokenStore;
import dev.valeria.vcc.core.http.McpHttpServer;
import dev.valeria.vcc.core.http.PortPicker;
import dev.valeria.vcc.core.mcp.McpProtocol;
import dev.valeria.vcc.core.tools.ToolRegistry;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.Assert.*;

public class StdioBridgeTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private McpHttpServer server;
    private Path tokenFile;

    @Before
    public void start() throws Exception {
        tokenFile = tmp.getRoot().toPath().resolve("config/vcc/token");
        TokenStore store = TokenStore.loadOrCreate(tokenFile);
        server = new McpHttpServer(new McpProtocol(new ToolRegistry(), Optional::empty, "vcc-fabric-client", "0.1.0", null), store, 0);
        server.start();
    }

    @After
    public void stop() {
        server.close();
    }

    private List<String> run(BridgeConfig cfg, String... lines) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream log = new ByteArrayOutputStream();
        StdioBridge.run(new BufferedReader(new StringReader(String.join("\n", lines) + "\n")),
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(log, true, StandardCharsets.UTF_8), cfg);
        String s = out.toString(StandardCharsets.UTF_8);
        return s.isEmpty() ? List.of() : Arrays.asList(s.split("\n"));
    }

    private BridgeConfig cfg() {
        return BridgeConfig.resolve(new String[]{"--port", String.valueOf(server.port()), "--token-file", tokenFile.toString()}, tmp.getRoot().toPath());
    }

    @Test
    public void relaysRequestAsOneLine() {
        List<String> out = run(cfg(), "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\"}}");
        assertEquals(1, out.size());
        JsonObject r = JsonParser.parseString(out.get(0)).getAsJsonObject();
        assertEquals(1, r.get("id").getAsInt());
        assertEquals("2025-06-18", r.getAsJsonObject("result").get("protocolVersion").getAsString());
    }

    @Test
    public void notificationProducesNoOutput() {
        assertTrue(run(cfg(), "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}").isEmpty());
    }

    @Test
    public void serverDownGivesErrorWithSameId() throws Exception {
        int free = PortPicker.pick(40100, 40199);
        BridgeConfig down = BridgeConfig.resolve(new String[]{"--port", String.valueOf(free), "--token-file", tokenFile.toString()}, tmp.getRoot().toPath());
        List<String> out = run(down, "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/list\"}");
        assertEquals(1, out.size());
        JsonObject r = JsonParser.parseString(out.get(0)).getAsJsonObject();
        assertEquals(7, r.get("id").getAsInt());
        assertEquals(-32000, r.getAsJsonObject("error").get("code").getAsInt());
        assertTrue(r.getAsJsonObject("error").get("message").getAsString().contains("Minecraft"));
    }

    @Test
    public void stringIdsSurvive() {
        List<String> out = run(cfg(), "{\"jsonrpc\":\"2.0\",\"id\":\"a-1\",\"method\":\"ping\"}");
        assertEquals("a-1", JsonParser.parseString(out.get(0)).getAsJsonObject().get("id").getAsString());
    }

    @Test
    public void wrongTokenGivesErrorWithSameId() throws Exception {
        Path other = tmp.getRoot().toPath().resolve("other-token");
        Files.writeString(other, "x".repeat(43));
        BridgeConfig bad = BridgeConfig.resolve(new String[]{"--port", String.valueOf(server.port()), "--token-file", other.toString()}, tmp.getRoot().toPath());
        JsonObject r = JsonParser.parseString(run(bad, "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"ping\"}").get(0)).getAsJsonObject();
        assertEquals(3, r.get("id").getAsInt());
        assertTrue(r.getAsJsonObject("error").get("message").getAsString().toLowerCase().contains("token"));
    }

    @Test
    public void severalRequestsAllAnswered() {
        List<String> out = run(cfg(),
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}",
                "",
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}",
                "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"ping\"}");
        assertEquals(3, out.size());
    }

    @Test
    public void idExtractionIgnoresNestedIds() {
        assertEquals("7", StdioBridge.topLevelId("{\"jsonrpc\":\"2.0\",\"method\":\"tools/call\",\"params\":{\"arguments\":{\"id\":99,\"s\":\"\\\"id\\\":5\"}},\"id\":7}"));
        assertEquals("\"a\\\"b\"", StdioBridge.topLevelId("{\"id\":\"a\\\"b\",\"method\":\"ping\"}"));
        assertNull(StdioBridge.topLevelId("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\",\"params\":{\"id\":1}}"));
        assertEquals("-3", StdioBridge.topLevelId("{ \"id\" : -3 }"));
    }

    @Test
    public void bridgeConfigReadsFileAndArgsOverride() throws Exception {
        Path home = tmp.newFolder("home").toPath();
        // Backslashes and quotes must survive the JSON round trip (Windows paths have backslashes).
        Path tf = tmp.getRoot().toPath().resolve("we\\ird \"dir\"").resolve("token");
        BridgeConfig.write(home, 25712, tf);
        assertTrue(Files.isRegularFile(home.resolve(".vcc/bridge.json")));
        BridgeConfig fromFile = BridgeConfig.resolve(new String[0], home);
        assertEquals(25712, fromFile.port());
        assertEquals(tf.toString(), fromFile.tokenFile().toString());
        BridgeConfig overridden = BridgeConfig.resolve(new String[]{"--port", "25719"}, home);
        assertEquals(25719, overridden.port());
        assertEquals(tf.toString(), overridden.tokenFile().toString());
    }

    @Test
    public void bridgeConfigDefaultsWithoutFile() {
        BridgeConfig c = BridgeConfig.resolve(new String[0], tmp.getRoot().toPath().resolve("nohome"));
        assertEquals(25710, c.port());
        assertNull(c.tokenFile());
    }

    // Review I6: the bridge starts before Minecraft, so it re-reads the port for every request.
    @Test
    public void portIsReReadFromBridgeJsonEachRequest() throws Exception {
        Path home = tmp.newFolder("home2").toPath();
        BridgeConfig.write(home, 40999, tokenFile);
        BridgeConfig c = BridgeConfig.resolve(new String[0], home);
        assertEquals(40999, c.currentPort());
        BridgeConfig.write(home, server.port(), tokenFile);
        assertEquals(server.port(), c.currentPort());
        List<String> out = run(c, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}");
        assertTrue(out.get(0).contains("\"result\""));
    }

    @Test
    public void explicitPortArgumentWins() throws Exception {
        Path home = tmp.newFolder("home3").toPath();
        BridgeConfig.write(home, 40998, tokenFile);
        BridgeConfig c = BridgeConfig.resolve(new String[]{"--port", "40997"}, home);
        assertEquals(40997, c.currentPort());
    }
}
