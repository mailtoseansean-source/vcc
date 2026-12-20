package dev.valeria.vcc.core.bridge;

import java.io.BufferedReader;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * stdio MCP server for the Claude desktop app. Each JSON-RPC line on stdin is POSTed to the
 * running game; each response goes to stdout as one line. Logs go to stderr only.
 * Run: {@code java -cp vcc-fabric-client-<v>.jar dev.valeria.vcc.core.bridge.StdioBridge}
 */
public final class StdioBridge {
    private static final String NOT_RUNNING =
            "Minecraft isn't running with the VCC mod, or it's on a different port. Start Minecraft (it can sit on the title screen), then try again.";

    private StdioBridge() {}

    public static void main(String[] args) {
        PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
        PrintStream log = new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8);
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        BridgeConfig cfg = BridgeConfig.resolve(args, Path.of(System.getProperty("user.home")));
        log.println("[vcc-bridge] forwarding to 127.0.0.1:" + cfg.port() + " token file " + cfg.tokenFile());
        run(in, out, log, cfg);
    }

    public static void run(BufferedReader in, PrintStream out, PrintStream log, BridgeConfig cfg) {
        HttpClient http = HttpClient.newBuilder()
                .proxy(HttpClient.Builder.NO_PROXY)
                .connectTimeout(Duration.ofSeconds(3))
                .build();
        URI uri = URI.create("http://127.0.0.1:" + cfg.port() + "/mcp");
        ExecutorService pool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "vcc-bridge");
            t.setDaemon(true);
            return t;
        });
        try {
            String line;
            while ((line = in.readLine()) != null) {
                String msg = line.trim();
                if (msg.isEmpty()) continue;
                pool.execute(() -> forward(http, uri, msg, out, log, cfg));
            }
        } catch (IOException e) {
            log.println("[vcc-bridge] stdin closed: " + e.getMessage());
        }
        pool.shutdown();
        try {
            pool.awaitTermination(130, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void forward(HttpClient http, URI uri, String msg, PrintStream out, PrintStream log, BridgeConfig cfg) {
        String id = topLevelId(msg);
        try {
            String token = cfg.tokenFile() == null ? "" : Files.readString(cfg.tokenFile(), StandardCharsets.US_ASCII).trim();
            HttpRequest req = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(120))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json, text/event-stream")
                    .header("Authorization", "Bearer " + token)
                    .POST(HttpRequest.BodyPublishers.ofString(msg, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int status = res.statusCode();
            String body = res.body() == null ? "" : res.body().trim();
            if (status == 202 || (status == 200 && body.isEmpty())) return;
            if (body.startsWith("{") && body.contains("\"jsonrpc\"")) {
                write(out, body);
                return;
            }
            String why = switch (status) {
                case 401 -> "The game rejected the token. Restart Minecraft, or run /vcc setup in game and update the Claude config.";
                case 403 -> "The game refused the connection (origin check).";
                default -> "The game answered HTTP " + status + ".";
            };
            reply(out, id, why);
        } catch (ConnectException e) {
            reply(out, id, NOT_RUNNING);
        } catch (HttpTimeoutException e) {
            reply(out, id, "The game didn't answer in time.");
        } catch (IOException e) {
            String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            if (e.getCause() instanceof ConnectException || m.toLowerCase().contains("connect")) reply(out, id, NOT_RUNNING);
            else if (e instanceof java.nio.file.NoSuchFileException) reply(out, id, "Token file not found: " + m + ". Start Minecraft with the VCC mod once to create it.");
            else reply(out, id, "Bridge error: " + m);
            log.println("[vcc-bridge] " + m);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void reply(PrintStream out, String id, String message) {
        if (id == null) return; // notifications get no reply
        write(out, "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"error\":{\"code\":-32000,\"message\":\""
                + BridgeConfig.escape(message) + "\"}}");
    }

    private static void write(PrintStream out, String line) {
        synchronized (out) {
            out.print(line.replace("\n", " ").replace("\r", " "));
            out.print('\n');
            out.flush();
        }
    }

    /**
     * The raw JSON text of the top-level "id" member (a number or a quoted string), or null.
     * Scans with a depth counter so ids nested in params are ignored.
     */
    static String topLevelId(String json) {
        int depth = 0;
        int n = json.length();
        for (int i = 0; i < n; i++) {
            char c = json.charAt(i);
            if (c == '"') {
                int end = skipString(json, i);
                if (depth == 1 && json.substring(i, end).equals("\"id\"")) {
                    int j = end;
                    while (j < n && Character.isWhitespace(json.charAt(j))) j++;
                    if (j < n && json.charAt(j) == ':') {
                        j++;
                        while (j < n && Character.isWhitespace(json.charAt(j))) j++;
                        if (j < n && json.charAt(j) == '"') return json.substring(j, skipString(json, j));
                        int k = j;
                        while (k < n && (Character.isDigit(json.charAt(k)) || "-+.eE".indexOf(json.charAt(k)) >= 0)) k++;
                        if (k > j) return json.substring(j, k);
                        return null; // null or another type
                    }
                }
                i = end - 1;
            } else if (c == '{' || c == '[') depth++;
            else if (c == '}' || c == ']') depth--;
        }
        return null;
    }

    /** Index just past the closing quote of the string starting at {@code start}. */
    private static int skipString(String s, int start) {
        int i = start + 1;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '\\') i += 2;
            else if (c == '"') return i + 1;
            else i++;
        }
        return s.length();
    }
}
