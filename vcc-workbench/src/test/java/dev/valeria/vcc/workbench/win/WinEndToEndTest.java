package dev.valeria.vcc.workbench.win;

import dev.valeria.vcc.workbench.PaperDownloads;
import dev.valeria.vcc.workbench.TestServers;
import dev.valeria.vcc.workbench.Workspace;
import dev.valeria.vcc.workbench.sandbox.LaunchSpec;
import dev.valeria.vcc.workbench.sandbox.Limits;
import dev.valeria.vcc.workbench.sandbox.Proc;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** The real workloads inside the sandbox: a Gradle build and a Paper server, the same way the helper runs them. */
public class WinEndToEndTest {
    private static Path ws;
    private static WinSandboxLauncher launcher;
    private static Path jdk;

    @BeforeClass public static void setUp() throws Exception {
        assumeTrue("Windows only", System.getProperty("os.name").toLowerCase().startsWith("windows"));
        ws = Files.createTempDirectory("vcc-e2e").toRealPath().resolve("VCC");
        new Workspace(Files.createDirectories(ws)).init();
        launcher = new WinSandboxLauncher(ws.getParent().resolve("grants.txt"), ws);
        jdk = Path.of(System.getProperty("java.home"));
        TestParents.allow(launcher, List.of(ws, jdk, Path.of(Win32.class.getProtectionDomain().getCodeSource().getLocation().toURI())));
    }

    private static Path[] own(String box) throws Exception {
        Path b = ws.resolve("sandboxes").resolve(box);
        return new Path[]{Files.createDirectories(b.resolve("home")), Files.createDirectories(b.resolve("tmp"))};
    }

    @Test public void selfTestPassesOnThisMachine() throws Exception {
        String out = launcher.selfTest(ws);
        System.out.println(out);
        assertTrue(out, out.startsWith("SANDBOX SELF-TEST PASSED"));
    }

    @Test public void gradleBuildsInsideTheSandbox() throws Exception {
        Path repo = Path.of(System.getProperty("user.dir")).getParent();
        Path project = Files.createDirectories(ws.resolve("plugins/e2e"));
        Files.copy(repo.resolve("gradlew.bat"), project.resolve("gradlew.bat"));
        Files.createDirectories(project.resolve("gradle/wrapper"));
        Files.copy(repo.resolve("gradle/wrapper/gradle-wrapper.jar"), project.resolve("gradle/wrapper/gradle-wrapper.jar"));
        Files.copy(repo.resolve("gradle/wrapper/gradle-wrapper.properties"), project.resolve("gradle/wrapper/gradle-wrapper.properties"));
        Files.writeString(project.resolve("settings.gradle"), "rootProject.name = 'e2e'\n");
        Files.writeString(project.resolve("build.gradle"), "plugins { id 'java' }\n");
        Files.createDirectories(project.resolve("src/main/java/e2e"));
        Files.writeString(project.resolve("src/main/java/e2e/Hello.java"), "package e2e; public class Hello { }\n");
        Path gradleHome = Files.createDirectories(ws.resolve(".gradle-home"));
        Path[] o = own("vcc.build.plugins.e2e");
        LaunchSpec spec = new LaunchSpec(List.of(project.resolve("gradlew.bat").toString(), "build", "-Dorg.gradle.jvmargs=-Xmx1g",
                "--console=plain", "--no-daemon", "--no-watch-fs", "--stacktrace"), project,
                Map.of("JAVA_HOME", jdk.toString(), "GRADLE_OPTS", "-Xmx256m", "GRADLE_USER_HOME", gradleHome.toString(),
                        "JAVA_TOOL_OPTIONS", "-Xmx1g -Duser.home=" + o[0]),
                Limits.BUILD, "vcc.build.plugins.e2e", List.of(project, gradleHome, o[0], o[1]), List.of(jdk), true, o[0], o[1]);
        try (Proc p = launcher.launch(spec)) {
            String out = new String(p.output().readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(p.waitFor(Duration.ofMinutes(10)));
            System.out.println("GRADLE IN SANDBOX (exit " + p.exitCode() + "):\n" + out + "\n" + p.stats());
            assertEquals(out, 0, p.exitCode());
        }
        assertTrue(Files.exists(project.resolve("build/libs/e2e.jar")));
    }

    /**
     * Sean's own first steps with a real plugin, through the same tools Claude calls: pin with internet, build offline
     * twice, change the source and version and build offline, clean build, build offline again.
     */
    @Test public void aPluginIsPinnedThenBuiltOfflineAgainAndAgain() throws Exception {
        Path repo = Path.of(System.getProperty("user.dir")).getParent();
        Path project = Files.createDirectories(ws.resolve("plugins/seq/gradle/wrapper")).getParent().getParent();
        for (String f : List.of("gradlew.bat", "gradle/wrapper/gradle-wrapper.jar")) Files.copy(repo.resolve(f), project.resolve(f));
        StringBuilder props = new StringBuilder(); // not pinned yet, like a new project
        for (String line : Files.readAllLines(repo.resolve("gradle/wrapper/gradle-wrapper.properties"))) {
            if (!line.startsWith("distributionSha256Sum")) props.append(line).append('\n');
        }
        Files.writeString(project.resolve("gradle/wrapper/gradle-wrapper.properties"), props);
        Files.writeString(project.resolve("settings.gradle"), "rootProject.name = 'seq'\n");
        Files.writeString(project.resolve("gradle.properties"), "version=0.1.0\n");
        Files.writeString(project.resolve("build.gradle"), """
                plugins { id 'java' }
                repositories { mavenCentral(); maven { url = 'https://repo.papermc.io/repository/maven-public/' } }
                dependencies { compileOnly 'io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT' }
                tasks.withType(JavaCompile).configureEach { options.release = 21 }
                """);
        Path src = Files.createDirectories(project.resolve("src/main/java/seq")).resolve("Seq.java");
        Files.writeString(src, "package seq; public final class Seq extends org.bukkit.plugin.java.JavaPlugin { String v = \"one\"; }\n");

        java.time.Clock clock = java.time.Clock.systemDefaultZone();
        Path logs = ws.resolve("logs");
        dev.valeria.vcc.workbench.WorkbenchLog log = new dev.valeria.vcc.workbench.WorkbenchLog(logs, clock);
        dev.valeria.vcc.workbench.StopSwitch stop = new dev.valeria.vcc.workbench.StopSwitch(ws);
        dev.valeria.vcc.workbench.JobRunner runner = new dev.valeria.vcc.workbench.JobRunner(logs, stop, log, 50L * 1024 * 1024, launcher);
        var registry = new dev.valeria.vcc.core.tools.ToolRegistry();
        new dev.valeria.vcc.workbench.WorkbenchTools(new Workspace(ws), stop, runner, log,
                new dev.valeria.vcc.workbench.ApprovalStore(ws.getParent().resolve("seq-approvals.json")), (title, body) -> true,
                () -> java.util.Optional.of(jdk), clock, Duration.ofMinutes(5),
                new dev.valeria.vcc.workbench.Backups(ws, dev.valeria.vcc.workbench.Settings.DEFAULTS, clock, () -> Long.MAX_VALUE)).register(registry);
        try {
            tool(registry, "gradle_pin", "{\"project\":\"seq\"}");
            String offline = "{\"project\":\"seq\",\"tasks\":[\"build\"]}";
            tool(registry, "gradle_run", offline);
            tool(registry, "gradle_run", offline);
            Files.writeString(src, Files.readString(src).replace("one", "two"));
            Files.writeString(project.resolve("gradle.properties"), "version=0.1.1\n");
            tool(registry, "gradle_run", offline);
            assertEquals("the edited version is filed", 1, filed("seq-0.1.1.jar"));
            tool(registry, "gradle_run", "{\"project\":\"seq\",\"tasks\":[\"build\"],\"clean\":true,\"internet\":true}");
            assertEquals("the clean build is filed too", 2, filed("seq-0.1.1.jar"));
            tool(registry, "gradle_run", offline);
        } finally {
            runner.close();
        }
    }

    private static long filed(String jar) throws Exception {
        try (var w = Files.walk(ws.resolve("builds").resolve("seq"))) {
            return w.filter(p -> p.getFileName().toString().equals(jar)).count();
        }
    }

    private static String tool(dev.valeria.vcc.core.tools.ToolRegistry registry, String name, String args) throws Exception {
        var r = registry.call(name, com.google.gson.JsonParser.parseString(args).getAsJsonObject());
        System.out.println("TOOL " + name + " " + args + "\n" + r.firstText());
        assertFalse(r.firstText(), r.isError());
        assertTrue(r.firstText(), r.firstText().contains("DONE (exit 0)"));
        return r.firstText();
    }

    @Test public void paperRunsOnlineOnceThenOffline() throws Exception {
        HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        PaperDownloads.Build b = PaperDownloads.latestStable("1.21.11", PaperDownloads.fetchBuildsJson(http, "1.21.11"));
        PaperDownloads.download(http, b, ws.resolve("downloads"));
        Path dir = TestServers.create(new Workspace(ws), "e2e", b.fileName());
        TestServers.acceptEula(dir);
        Files.writeString(dir.resolve("server.properties"), Files.readString(dir.resolve("server.properties")).replace("server-port=25565", "server-port=25590"));

        TestServers.setOnlineMode(dir, true);
        String first = runServer(dir, true, "version");
        assertTrue(first, first.contains("Done ("));
        assertTrue(TestServers.hasMojangJar(dir));

        TestServers.setOnlineMode(dir, false);
        relayCheck = true;
        String second = runServer(dir, false, "plugins");
        relayCheck = false;
        assertTrue("status ping through the relay: " + pingResult, pingResult.contains("\"version\""));
        assertTrue(second, second.contains("Done ("));
        assertTrue(second, second.contains("Starting Minecraft server on 127.0.0.1:25590"));
    }

    private static String pingThroughRelay(Path dir, Path[] o) {
        Path sock = dir.resolve(dev.valeria.vcc.workbench.sandbox.Relay.SOCKET_NAME);
        try {
            Path classes = Path.of(dev.valeria.vcc.workbench.sandbox.Relay.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Proc relay = launcher.launch(new LaunchSpec(List.of(jdk.resolve("bin").resolve("java.exe").toString(), "-Xmx64m", "-cp", classes.toString(),
                    "dev.valeria.vcc.workbench.sandbox.Relay", sock.toString(), "25590"), dir, Map.of("JAVA_TOOL_OPTIONS", "-Duser.home=" + o[0]),
                    new Limits(512, 10, 4), "vcc.server.e2e", List.of(dir, o[0], o[1]), List.of(jdk, classes), false, o[0], o[1]));
            try (relay) {
                BufferedReader r = new BufferedReader(new InputStreamReader(relay.output(), StandardCharsets.UTF_8));
                String line;
                while ((line = r.readLine()) != null && !line.contains("RELAY READY")) System.out.println("RELAY inside: " + line);
                System.out.println("RELAY inside: " + line);
                int port;
                try (java.net.ServerSocket free = new java.net.ServerSocket(0)) {
                    port = free.getLocalPort();
                }
                try (dev.valeria.vcc.workbench.sandbox.Relay.Outside out = new dev.valeria.vcc.workbench.sandbox.Relay.Outside(port, sock)) {
                    String json = statusPing(port);
                    System.out.println("RELAY status ping: " + json);
                    return json;
                }
            }
        } catch (Exception e) {
            System.out.println("RELAY failed: " + e);
            return e.toString();
        }
    }

    private static boolean relayCheck;
    private static String pingResult = "";

    /** A Minecraft "server list ping" (handshake + status request), the same thing the multiplayer screen sends. */
    static String statusPing(int port) throws Exception {
        try (java.net.Socket s = new java.net.Socket()) {
            s.connect(new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), port), 5000);
            s.setSoTimeout(10000);
            java.io.ByteArrayOutputStream hs = new java.io.ByteArrayOutputStream();
            writeVarInt(hs, 0x00);
            writeVarInt(hs, 774);
            byte[] host = "localhost".getBytes(StandardCharsets.UTF_8);
            writeVarInt(hs, host.length);
            hs.write(host);
            hs.write((port >> 8) & 0xFF);
            hs.write(port & 0xFF);
            writeVarInt(hs, 1);
            java.io.OutputStream out = s.getOutputStream();
            java.io.ByteArrayOutputStream pkt = new java.io.ByteArrayOutputStream();
            writeVarInt(pkt, hs.size());
            hs.writeTo(pkt);
            writeVarInt(pkt, 1);
            pkt.write(0x00);
            out.write(pkt.toByteArray());
            out.flush();
            java.io.DataInputStream in = new java.io.DataInputStream(s.getInputStream());
            readVarInt(in);
            readVarInt(in);
            byte[] json = new byte[readVarInt(in)];
            in.readFully(json);
            return new String(json, StandardCharsets.UTF_8);
        }
    }

    private static void writeVarInt(java.io.OutputStream o, int v) throws java.io.IOException {
        while ((v & ~0x7F) != 0) {
            o.write((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        o.write(v);
    }

    private static int readVarInt(java.io.DataInputStream in) throws java.io.IOException {
        int v = 0, shift = 0;
        byte b;
        do {
            b = in.readByte();
            v |= (b & 0x7F) << shift;
            shift += 7;
        } while ((b & 0x80) != 0);
        return v;
    }

    private static String runServer(Path dir, boolean network, String command) throws Exception {
        Path[] o = own("vcc.server.e2e");
        List<String> cmd = TestServers.startCommand(jdk, dir, 1024);
        LaunchSpec spec = new LaunchSpec(cmd, dir, Map.of("JAVA_HOME", jdk.toString(), "JAVA_TOOL_OPTIONS", "-Duser.home=" + o[0]),
                Limits.server(1024), "vcc.server.e2e", List.of(dir, o[0], o[1]), List.of(jdk), network, o[0], o[1]);
        StringBuilder all = new StringBuilder();
        try (Proc p = launcher.launch(spec)) {
            Writer in = new OutputStreamWriter(p.input(), StandardCharsets.UTF_8);
            BufferedReader r = new BufferedReader(new InputStreamReader(p.output(), StandardCharsets.UTF_8));
            Thread reader = new Thread(() -> {
                try {
                    for (String l; (l = r.readLine()) != null; ) {
                        synchronized (all) {
                            all.append(l).append('\n');
                        }
                    }
                } catch (Exception ignored) {
                    // ended
                }
            });
            reader.start();
            long end = System.nanoTime() + TimeUnit.MINUTES.toNanos(5);
            while (System.nanoTime() < end) {
                synchronized (all) {
                    if (all.indexOf("Done (") >= 0) break;
                }
                if (p.waitFor(Duration.ofMillis(500))) break;
            }
            boolean ended;
            try {
                in.write(command + "\n");
                in.flush();
                Thread.sleep(3000);
                if (relayCheck) pingResult = pingThroughRelay(dir, o);
                in.write("stop\n");
                in.flush();
                ended = p.waitFor(Duration.ofSeconds(90));
            } catch (java.io.IOException e) {
                reader.join(10000);
                System.out.println("PAPER ENDED EARLY (network " + network + ", " + p.stats() + "): " + e + "\n" + all);
                throw e;
            }
            if (!ended) p.kill();
            reader.join(10000);
            System.out.println("PAPER IN SANDBOX (network " + network + ", " + p.stats() + "):\n" + all);
            assertTrue("server stopped by itself", ended);
        }
        return all.toString();
    }
}
