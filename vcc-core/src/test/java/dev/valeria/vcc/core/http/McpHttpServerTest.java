package dev.valeria.vcc.core.http;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.valeria.vcc.core.auth.TokenStore;
import dev.valeria.vcc.core.mcp.McpProtocol;
import dev.valeria.vcc.core.tools.ToolRegistry;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.Assert.*;

public class McpHttpServerTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private McpHttpServer server;
    private String token;
    private final HttpClient client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();
    private static final String INIT = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\"}}";

    @Before
    public void start() throws Exception {
        Path tokenFile = tmp.getRoot().toPath().resolve("token");
        TokenStore store = TokenStore.loadOrCreate(tokenFile);
        token = Files.readString(tokenFile).trim();
        McpProtocol mcp = new McpProtocol(new ToolRegistry(), Optional::empty, "vcc-fabric-client", "0.1.0", null);
        server = new McpHttpServer(mcp, store, 0);
        server.start();
    }

    @After
    public void stop() {
        server.close();
    }

    private HttpRequest.Builder req() {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + "/mcp"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream");
    }

    private HttpResponse<String> post(HttpRequest.Builder b, String body) throws Exception {
        return client.send(b.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest.Builder authed() {
        return req().header("Authorization", "Bearer " + token);
    }

    @Test
    public void rejectsMissingToken() throws Exception {
        assertEquals(401, post(req(), INIT).statusCode());
    }

    @Test
    public void rejectsWrongToken() throws Exception {
        assertEquals(401, post(req().header("Authorization", "Bearer nope"), INIT).statusCode());
    }

    @Test
    public void rejectsForeignOrigin() throws Exception {
        assertEquals(403, post(authed().header("Origin", "http://evil.example"), INIT).statusCode());
        assertEquals(403, post(authed().header("Origin", "http://localhost.evil.example"), INIT).statusCode());
        assertEquals(200, post(authed().header("Origin", "http://localhost"), INIT).statusCode());
        assertEquals(200, post(authed().header("Origin", "http://127.0.0.1:" + server.port()), INIT).statusCode());
    }

    @Test
    public void initializeReturns200Json() throws Exception {
        HttpResponse<String> r = post(authed(), INIT);
        assertEquals(200, r.statusCode());
        assertTrue(r.headers().firstValue("Content-Type").orElse("").startsWith("application/json"));
        JsonObject body = JsonParser.parseString(r.body()).getAsJsonObject();
        assertTrue(body.getAsJsonObject("result").has("protocolVersion"));
    }

    @Test
    public void notificationReturns202() throws Exception {
        HttpResponse<String> r = post(authed(), "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");
        assertEquals(202, r.statusCode());
        assertEquals("", r.body());
    }

    @Test
    public void getReturns405() throws Exception {
        HttpResponse<String> r = client.send(authed().GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(405, r.statusCode());
    }

    @Test
    public void oversizeBodyReturns413() throws Exception {
        String big = "{\"x\":\"" + "a".repeat(1024 * 1024) + "\"}";
        assertEquals(413, post(authed(), big).statusCode());
    }

    @Test
    public void badJsonReturns400WithParseError() throws Exception {
        HttpResponse<String> r = post(authed(), "{not json");
        assertEquals(400, r.statusCode());
        assertEquals(-32700, JsonParser.parseString(r.body()).getAsJsonObject().getAsJsonObject("error").get("code").getAsInt());
    }

    @Test
    public void batchArrayReturns400() throws Exception {
        assertEquals(400, post(authed(), "[" + INIT + "]").statusCode());
    }

    @Test
    public void headerBodyVersionMismatchReturns400() throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{\"_meta\":{\"io.modelcontextprotocol/protocolVersion\":\"2025-06-18\"}}}";
        assertEquals(400, post(authed().header("MCP-Protocol-Version", "2026-07-28"), body).statusCode());
    }

    @Test
    public void unsupportedModernVersionReturns400() throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{\"_meta\":{\"io.modelcontextprotocol/protocolVersion\":\"2030-01-01\"}}}";
        HttpResponse<String> r = post(authed(), body);
        assertEquals(400, r.statusCode());
        assertEquals(-32022, JsonParser.parseString(r.body()).getAsJsonObject().getAsJsonObject("error").get("code").getAsInt());
    }

    @Test
    public void modernRequestWithMatchingHeaderWorks() throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{\"_meta\":{\"io.modelcontextprotocol/protocolVersion\":\"2026-07-28\"}}}";
        HttpResponse<String> r = post(authed().header("MCP-Protocol-Version", "2026-07-28").header("Mcp-Method", "tools/list"), body);
        assertEquals(200, r.statusCode());
    }

    @Test
    public void wrongPathIs404() throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + "/other"))
                .header("Authorization", "Bearer " + token);
        assertEquals(404, post(b, INIT).statusCode());
    }

    @Test
    public void hostHeaderMustBeLocal() {
        assertTrue(McpHttpServer.hostHeaderOk("127.0.0.1:25710"));
        assertTrue(McpHttpServer.hostHeaderOk("localhost:25710"));
        assertTrue(McpHttpServer.hostHeaderOk("[::1]:25710"));
        assertFalse(McpHttpServer.hostHeaderOk("evil.example:25710"));
        assertFalse(McpHttpServer.hostHeaderOk("127.0.0.1.evil.example"));
    }

    @Test
    public void bindsLoopbackOnly() {
        assertTrue(server.address().getAddress().isLoopbackAddress());
    }
}
