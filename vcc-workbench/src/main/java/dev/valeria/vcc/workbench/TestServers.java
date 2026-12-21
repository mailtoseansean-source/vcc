package dev.valeria.vcc.workbench;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.stream.Stream;

/** Local Paper test servers under VCC\test-servers: created local-only, checked before every start. */
public final class TestServers {
    static final String EULA_URL = "https://aka.ms/MinecraftEULA";

    private TestServers() {}

    /** Reads a file in a server folder (which the server's sandbox can change) without following links. */
    private static String rd(Path file) throws IOException {
        try {
            return dev.valeria.vcc.workbench.sandbox.SafeFiles.read(file.getParent().getParent(), file);
        } catch (WorkbenchException e) {
            throw new IOException(e.getMessage());
        }
    }

    private static void wr(Path file, String text) throws IOException {
        try {
            dev.valeria.vcc.workbench.sandbox.SafeFiles.write(file.getParent().getParent(), file, text);
        } catch (WorkbenchException e) {
            throw new IOException(e.getMessage());
        }
    }

    static Path dir(Workspace ws, String name) throws WorkbenchException {
        if (name == null || !name.matches("[A-Za-z0-9_-]{1,32}") || Workspace.badName(name).isPresent()) {
            throw new WorkbenchException("Server names are short folder names like \"test1\", got \"" + name + "\".");
        }
        return ws.resolve("test-servers/" + name);
    }

    /** A new server folder with the jar from downloads/, local-only settings and eula=false. */
    public static Path create(Workspace ws, String name, String jarFileName) throws WorkbenchException, IOException {
        Path dir = dir(ws, name);
        if (Files.exists(dir)) throw new WorkbenchException("A test server called \"" + name + "\" already exists.");
        if (jarFileName == null || !jarFileName.matches("[A-Za-z0-9._-]{1,80}\\.jar")) {
            throw new WorkbenchException("Give the name of a jar in VCC\\downloads, like paper-1.21.11-41.jar.");
        }
        Path jar = ws.resolve("downloads/" + jarFileName);
        if (!Files.isRegularFile(jar)) throw new WorkbenchException("There's no " + jarFileName + " in VCC\\downloads.");
        Files.createDirectories(dir);
        Files.copy(jar, dir.resolve(jarFileName));
        Files.writeString(dir.resolve("server.properties"), String.join("\n",
                "# Written by the VCC workbench: a local test server, never Valeria.",
                "server-ip=127.0.0.1",
                "server-port=25565",
                "online-mode=true",
                "enable-rcon=false",
                "enable-query=false",
                "motd=VCC local test server",
                "max-players=4",
                "spawn-protection=0",
                "view-distance=10",
                "white-list=false",
                ""));
        Files.writeString(dir.resolve("eula.txt"), "# Sean accepts the Minecraft EULA (" + EULA_URL + ") through the workbench.\neula=false\n");
        return dir;
    }

    public static void acceptEula(Path dir) throws IOException {
        wr(dir.resolve("eula.txt"), "# Accepted by Sean through the VCC workbench Allow window. " + EULA_URL + "\neula=true\n");
    }

    public static void requireReady(Path dir) throws WorkbenchException, IOException {
        if (!Files.isDirectory(dir)) throw new WorkbenchException("No such test server.");
        String eula = Files.exists(dir.resolve("eula.txt")) ? rd(dir.resolve("eula.txt")) : "";
        if (!eula.lines().anyMatch(l -> l.trim().equals("eula=true"))) {
            throw new WorkbenchException("The Minecraft EULA isn't accepted for this server yet: run server_accept_eula first.");
        }
        List<String> problems = check(dir);
        if (!problems.isEmpty()) throw new WorkbenchException("The server isn't local-only:\n- " + String.join("\n- ", problems));
        jar(dir);
    }

    /** Anything that would let this server reach or be reached from outside this PC, or join a proxy network. */
    public static List<String> check(Path dir) throws IOException {
        List<String> out = new ArrayList<>();
        Properties p = new Properties();
        try (var r = new java.io.StringReader(rd(dir.resolve("server.properties")))) {
            p.load(r);
        }
        String ip = p.getProperty("server-ip", "").trim();
        if (!ip.equals("127.0.0.1") && !ip.equals("localhost")) out.add("server-ip is \"" + ip + "\"; it must be 127.0.0.1");
        if ("true".equalsIgnoreCase(p.getProperty("enable-rcon", "false").trim())) out.add("enable-rcon is on");
        if ("true".equalsIgnoreCase(p.getProperty("enable-query", "false").trim())) out.add("enable-query is on");
        Path paperGlobal = dir.resolve("config/paper-global.yml");
        if (Files.exists(paperGlobal) && yamlFlagOn(rd(paperGlobal), "velocity")) out.add("Velocity proxy forwarding is on (config/paper-global.yml)");
        Path spigot = dir.resolve("spigot.yml");
        if (Files.exists(spigot) && rd(spigot).lines().anyMatch(l -> l.trim().toLowerCase(Locale.ROOT).replace(" ", "").equals("bungeecord:true"))) {
            out.add("BungeeCord forwarding is on (spigot.yml)");
        }
        return out;
    }

    /** True when the block under {@code section} has "enabled: true" before the next block at the same indent. */
    private static boolean yamlFlagOn(String yaml, String section) {
        List<String> lines = yaml.lines().toList();
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i);
            if (!l.trim().equals(section + ":")) continue;
            int indent = l.indexOf(section);
            for (int j = i + 1; j < lines.size(); j++) {
                String m = lines.get(j);
                if (m.isBlank()) continue;
                int mi = m.length() - m.stripLeading().length();
                if (mi <= indent) break;
                if (m.trim().replace(" ", "").equalsIgnoreCase("enabled:true")) return true;
            }
        }
        return false;
    }

    static String jar(Path dir) throws WorkbenchException, IOException {
        try (Stream<Path> s = Files.list(dir)) {
            List<String> jars = s.map(f -> f.getFileName().toString()).filter(n -> n.endsWith(".jar")).sorted().toList();
            if (jars.size() != 1) throw new WorkbenchException("The server folder must hold exactly one server jar, found " + jars + ".");
            return jars.get(0);
        }
    }

    /** Paper's launcher downloads Mojang's server jar into cache/ on the first start. */
    public static boolean hasMojangJar(Path dir) throws IOException {
        Path cache = dir.resolve("cache");
        if (!Files.isDirectory(cache)) return false;
        try (Stream<Path> s = Files.list(cache)) {
            return s.anyMatch(f -> f.getFileName().toString().matches("mojang_.*\\.jar"));
        }
    }

    /** Sets one server.properties value, keeping the rest. */
    public static void setProperty(Path dir, String key, String value) throws IOException {
        Path f = dir.resolve("server.properties");
        List<String> lines = new ArrayList<>(rd(f).lines().toList());
        boolean found = false;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).trim().startsWith(key + "=")) {
                lines.set(i, key + "=" + value);
                found = true;
            }
        }
        if (!found) lines.add(key + "=" + value);
        wr(f, String.join("\n", lines) + "\n");
    }

    /** online-mode follows the session's internet: with no internet Mojang can't check logins. */
    public static void setOnlineMode(Path dir, boolean online) throws IOException {
        Path f = dir.resolve("server.properties");
        List<String> lines = new ArrayList<>(rd(f).lines().toList());
        boolean found = false;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).trim().startsWith("online-mode=")) {
                lines.set(i, "online-mode=" + online);
                found = true;
            }
        }
        if (!found) lines.add("online-mode=" + online);
        wr(f, String.join("\n", lines) + "\n");
    }

    public static List<String> startCommand(Path java21, Path dir, int memoryMb) throws WorkbenchException, IOException {
        return List.of(java21.resolve("bin").resolve(JavaLocator.javaExe()).toString(),
                "-Xms" + Math.min(1024, memoryMb) + "M", "-Xmx" + memoryMb + "M", "-jar", jar(dir), "--nogui");
    }
}
