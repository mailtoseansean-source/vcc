package dev.valeria.vcc.core.http;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.valeria.vcc.core.auth.TokenStore;
import dev.valeria.vcc.core.mcp.McpErrors;
import dev.valeria.vcc.core.mcp.McpProtocol;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** MCP Streamable HTTP endpoint on 127.0.0.1 only. JSON responses, no SSE. Path {@code /mcp}. */
public final class McpHttpServer implements AutoCloseable {
    public static final int MAX_BODY = 1024 * 1024;
    private static final Set<String> LOCAL_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]", "::1");

    private final McpProtocol protocol;
    private final TokenStore tokens;
    private final int requestedPort;
    private HttpServer server;
    private ExecutorService pool;

    public McpHttpServer(McpProtocol protocol, TokenStore tokens, int port) {
        this.protocol = protocol;
        this.tokens = tokens;
        this.requestedPort = port;
    }

    public void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), requestedPort), 16);
        AtomicInteger n = new AtomicInteger();
        pool = Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "vcc-http-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        server.setExecutor(pool);
        server.createContext("/mcp", this::handle);
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public InetSocketAddress address() {
        return server.getAddress();
    }

    @Override
    public void close() {
        if (server != null) server.stop(0);
        if (pool != null) pool.shutdownNow();
    }

    static boolean isLocalHostName(String host) {
        return host != null && LOCAL_HOSTS.contains(host.toLowerCase(Locale.ROOT));
    }

    /** Host header value like "127.0.0.1:25710" or "[::1]:25710". */
    static boolean hostHeaderOk(String hostHeader) {
        if (hostHeader == null) return true; // HTTP/1.0 clients; the socket is loopback anyway
        String h = hostHeader.trim();
        if (h.startsWith("[")) {
            int end = h.indexOf(']');
            return end > 0 && isLocalHostName(h.substring(0, end + 1));
        }
        int colon = h.indexOf(':');
        return isLocalHostName(colon >= 0 ? h.substring(0, colon) : h);
    }

    static boolean originOk(String origin) {
        if (origin == null) return true; // not a browser
        try {
            URI u = URI.create(origin.trim());
            return u.getHost() != null && isLocalHostName(u.getHost());
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private void handle(HttpExchange ex) throws IOException {
        try (ex) {
            if (!"/mcp".equals(ex.getRequestURI().getPath())) {
                send(ex, 404, null);
                return;
            }
            var h = ex.getRequestHeaders();
            if (!originOk(h.getFirst("Origin")) || !hostHeaderOk(h.getFirst("Host"))) {
                send(ex, 403, null);
                return;
            }
            if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
                ex.getResponseHeaders().set("Allow", "POST");
                send(ex, 405, null);
                return;
            }
            String auth = h.getFirst("Authorization");
            String presented = auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7) ? auth.substring(7).trim() : null;
            if (!tokens.matches(presented)) {
                ex.getResponseHeaders().set("WWW-Authenticate", "Bearer");
                send(ex, 401, null);
                return;
            }
            byte[] body = readLimited(ex.getRequestBody());
            if (body == null) {
                send(ex, 413, null);
                return;
            }
            JsonElement parsed;
            try {
                parsed = JsonParser.parseString(new String(body, StandardCharsets.UTF_8));
            } catch (JsonParseException e) {
                send(ex, 400, McpErrors.error(null, McpErrors.PARSE_ERROR, "Parse error", null));
                return;
            }
            if (!parsed.isJsonObject()) {
                send(ex, 400, McpErrors.error(null, McpErrors.INVALID_REQUEST, "Send one JSON-RPC object per request", null));
                return;
            }
            JsonObject msg = parsed.getAsJsonObject();
            String headerVersion = h.getFirst("MCP-Protocol-Version");
            String bodyVersion = McpProtocol.metaVersion(msg);
            if (headerVersion != null && bodyVersion != null && !headerVersion.trim().equals(bodyVersion)) {
                send(ex, 400, McpErrors.error(msg.get("id"), McpErrors.INVALID_REQUEST,
                        "MCP-Protocol-Version header " + headerVersion + " does not match _meta " + bodyVersion, null));
                return;
            }
            Optional<JsonObject> response = protocol.handle(msg);
            if (response.isEmpty()) {
                send(ex, 202, null);
                return;
            }
            int status = McpErrors.codeOf(response.get()) == McpErrors.UNSUPPORTED_PROTOCOL_VERSION ? 400 : 200;
            send(ex, status, response.get());
        }
    }

    /** Reads at most MAX_BODY bytes; returns null when the body is bigger (the rest is drained). */
    private static byte[] readLimited(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        long total = 0;
        int r;
        while ((r = in.read(buf)) != -1) {
            total += r;
            if (total <= MAX_BODY) out.write(buf, 0, r);
            if (total > 16L * MAX_BODY) break;
        }
        return total > MAX_BODY ? null : out.toByteArray();
    }

    private static void send(HttpExchange ex, int status, JsonObject json) throws IOException {
        if (json == null) {
            ex.sendResponseHeaders(status, -1);
            return;
        }
        byte[] bytes = json.toString().getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
