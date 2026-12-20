package dev.valeria.vcc.client;

import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Optional;

/**
 * Keeps a copy of this jar at ~/.vcc/vcc-bridge.jar (a path that never changes between mod updates) and writes the
 * Claude desktop config snippet next to it. The snippet starts the stdio bridge with the same Java that runs Minecraft.
 */
public final class SetupFiles {
    private SetupFiles() {}

    public static Path home() {
        return Path.of(System.getProperty("user.home")).resolve(".vcc");
    }

    public static Path desktopSnippet() {
        return home().resolve("claude_desktop_config_snippet.json");
    }

    /** The java executable running this game; javaw becomes java so stdio works on Windows. */
    public static String javaCommand() {
        String cmd = ProcessHandle.current().info().command().orElse("java");
        Path p = Path.of(cmd);
        String name = p.getFileName().toString();
        if (name.equalsIgnoreCase("javaw.exe")) {
            Path java = p.resolveSibling("java.exe");
            if (Files.exists(java)) return java.toString();
        }
        return cmd;
    }

    /** Copies the mod jar to ~/.vcc/vcc-bridge.jar. Returns the path, or the mod jar itself when copying fails. */
    public static Path installBridgeJar() {
        Optional<ModContainer> mod = FabricLoader.getInstance().getModContainer("vcc");
        if (mod.isEmpty()) return null;
        Path source = null;
        try {
            for (Path p : mod.get().getOrigin().getPaths()) {
                if (p.toString().endsWith(".jar")) source = p;
            }
        } catch (UnsupportedOperationException nested) {
            return null; // loaded from inside another jar
        }
        if (source == null) return null; // running from an IDE: no jar
        Path target = home().resolve("vcc-bridge.jar");
        try {
            Files.createDirectories(home());
            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
            return target;
        } catch (IOException e) {
            // In use by a running bridge on Windows: keep the old copy if there is one.
            return Files.exists(target) ? target : source;
        }
    }

    static String json(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    public static void writeDesktopSnippet(VccContext ctx) throws IOException {
        if (ctx.bridgeJar == null) return;
        String body = "{\n  \"mcpServers\": {\n    \"vcc\": {\n      \"command\": " + json(javaCommand()) + ",\n      \"args\": ["
                + String.join(", ", List.of(json("-cp"), json(ctx.bridgeJar.toString()), json("dev.valeria.vcc.core.bridge.StdioBridge")))
                + "]\n    }\n  }\n}\n";
        Files.createDirectories(home());
        Files.writeString(desktopSnippet(), body, StandardCharsets.UTF_8);
    }

    public static String claudeCodeCommand(VccContext ctx) {
        return "claude mcp add vcc -- " + json(javaCommand()) + " -cp " + json(String.valueOf(ctx.bridgeJar)) + " dev.valeria.vcc.core.bridge.StdioBridge";
    }
}
