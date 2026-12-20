package dev.valeria.vcc.core.bridge;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where the running game listens. The mod writes {@code ~/.vcc/bridge.json} on start;
 * {@code --port} and {@code --token-file} override it. No libraries: the bridge runs on a bare JVM.
 */
public final class BridgeConfig {
    public static final int DEFAULT_PORT = 25710;
    private static final Pattern PORT = Pattern.compile("\"port\"\\s*:\\s*(\\d+)");
    private static final Pattern TOKEN_FILE = Pattern.compile("\"tokenFile\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    private final int port;
    private final Path tokenFile;
    private final Path file;
    private final boolean portFromArgs;

    private BridgeConfig(int port, Path tokenFile, Path file, boolean portFromArgs) {
        this.port = port;
        this.tokenFile = tokenFile;
        this.file = file;
        this.portFromArgs = portFromArgs;
    }

    /**
     * The port to use now. Claude starts the bridge before Minecraft, and the game may pick another port
     * (25711-25719) when 25710 is busy, so this re-reads bridge.json unless --port was given.
     */
    public int currentPort() {
        if (portFromArgs || file == null || !Files.isRegularFile(file)) return port;
        try {
            Matcher m = PORT.matcher(Files.readString(file, StandardCharsets.UTF_8));
            return m.find() ? Integer.parseInt(m.group(1)) : port;
        } catch (IOException | RuntimeException e) {
            return port;
        }
    }

    public int port() {
        return port;
    }

    /** May be null when neither the file nor the arguments name one. */
    public Path tokenFile() {
        return tokenFile;
    }

    public static Path file(Path home) {
        return home.resolve(".vcc").resolve("bridge.json");
    }

    public static BridgeConfig resolve(String[] args, Path home) {
        int port = DEFAULT_PORT;
        Path tokenFile = null;
        Path f = file(home);
        if (Files.isRegularFile(f)) {
            try {
                String json = Files.readString(f, StandardCharsets.UTF_8);
                Matcher m = PORT.matcher(json);
                if (m.find()) port = Integer.parseInt(m.group(1));
                Matcher t = TOKEN_FILE.matcher(json);
                if (t.find()) tokenFile = Path.of(unescape(t.group(1)));
            } catch (IOException | RuntimeException ignored) {
                // fall back to defaults and arguments
            }
        }
        boolean portFromArgs = false;
        for (int i = 0; i + 1 < args.length; i++) {
            if ("--port".equals(args[i])) {
                port = Integer.parseInt(args[++i]);
                portFromArgs = true;
            } else if ("--token-file".equals(args[i])) tokenFile = Path.of(args[++i]);
        }
        return new BridgeConfig(port, tokenFile, f, portFromArgs);
    }

    public static void write(Path home, int port, Path tokenFile) throws IOException {
        Path f = file(home);
        Files.createDirectories(f.getParent());
        String json = "{\"port\":" + port + ",\"tokenFile\":\"" + escape(tokenFile.toAbsolutePath().toString()) + "\"}\n";
        Files.writeString(f, json, StandardCharsets.UTF_8);
    }

    static String escape(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c == '\\' || c == '"') b.append('\\').append(c);
            else if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.toString();
    }

    static String unescape(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                if (n == 'u' && i + 4 < s.length()) {
                    b.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                    i += 4;
                } else b.append(n);
            } else b.append(c);
        }
        return b.toString();
    }
}
