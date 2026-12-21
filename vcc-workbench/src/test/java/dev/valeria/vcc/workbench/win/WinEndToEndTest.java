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
    private static Path java;

    @BeforeClass public static void setUp() throws Exception {
        assumeTrue("Windows only", System.getProperty("os.name").toLowerCase().startsWith("windows"));
        ws = Files.createTempDirectory("vcc-e2e").toRealPath().resolve("VCC");
        new Workspace(Files.createDirectories(ws)).init();
        launcher = new WinSandboxLauncher(ws.getParent().resolve("grants.txt"), ws);
        java = Path.of(System.getProperty("java.home"));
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
                "--console=plain", "--no-daemon", "--no-watch-fs", "-Dorg.gradle.native=false", "--stacktrace"), project,
                Map.of("JAVA_HOME", java.toString(), "GRADLE_OPTS", "-Xmx256m -Dorg.gradle.native=false", "GRADLE_USER_HOME", gradleHome.toString(),
                        "JAVA_TOOL_OPTIONS", "-Xmx1g -Duser.home=" + o[0]),
                Limits.BUILD, "vcc.build.plugins.e2e", List.of(project, gradleHome, o[0], o[1]), List.of(java), true, o[0], o[1]);
        try (Proc p = launcher.launch(spec)) {
            String out = new String(p.output().readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(p.waitFor(Duration.ofMinutes(10)));
            System.out.println("GRADLE IN SANDBOX (exit " + p.exitCode() + "):\n" + out + "\n" + p.stats());
            assertEquals(out, 0, p.exitCode());
        }
        assertTrue(Files.exists(project.resolve("build/libs/e2e.jar")));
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
        String second = runServer(dir, false, "plugins");
        assertTrue(second, second.contains("Done ("));
        assertTrue(second, second.contains("Starting Minecraft server on 127.0.0.1:25590"));
    }

    private static String runServer(Path dir, boolean network, String command) throws Exception {
        Path[] o = own("vcc.server.e2e");
        List<String> cmd = TestServers.startCommand(java, dir, 1024);
        LaunchSpec spec = new LaunchSpec(cmd, dir, Map.of("JAVA_HOME", java.toString(), "JAVA_TOOL_OPTIONS", "-Duser.home=" + o[0]),
                Limits.server(1024), "vcc.server.e2e", List.of(dir, o[0], o[1]), List.of(java), network, o[0], o[1]);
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
