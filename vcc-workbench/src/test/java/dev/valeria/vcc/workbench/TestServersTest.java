package dev.valeria.vcc.workbench;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

import static org.junit.Assert.*;

public class TestServersTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private Path root() throws Exception {
        Path r = tmp.getRoot().toPath().toRealPath();
        new Workspace(r).init();
        Files.writeString(r.resolve("downloads/paper-1.21.11-41.jar"), "jar");
        return r;
    }

    @Test public void createWritesALocalOnlyServer() throws Exception {
        Path root = root();
        Path dir = TestServers.create(new Workspace(root), "test1", "paper-1.21.11-41.jar");
        assertEquals(root.resolve("test-servers/test1"), dir);
        assertTrue(Files.exists(dir.resolve("paper-1.21.11-41.jar")));
        Properties p = new Properties();
        try (var r = Files.newBufferedReader(dir.resolve("server.properties"))) { p.load(r); }
        assertEquals("127.0.0.1", p.getProperty("server-ip"));
        assertEquals("false", p.getProperty("enable-rcon"));
        assertEquals("false", p.getProperty("enable-query"));
        assertEquals("true", p.getProperty("online-mode"));
        assertEquals("eula=false", Files.readString(dir.resolve("eula.txt")).trim().lines().reduce((a, b) -> b).orElse(""));
    }

    @Test(expected = WorkbenchException.class) public void createRefusesAnExistingServer() throws Exception {
        Workspace ws = new Workspace(root());
        TestServers.create(ws, "test1", "paper-1.21.11-41.jar");
        TestServers.create(ws, "test1", "paper-1.21.11-41.jar");
    }

    @Test(expected = WorkbenchException.class) public void createRefusesJarsOutsideDownloads() throws Exception {
        TestServers.create(new Workspace(root()), "test1", "../mods/x.jar");
    }

    @Test(expected = WorkbenchException.class) public void createRefusesBadNames() throws Exception {
        TestServers.create(new Workspace(root()), "CON", "paper-1.21.11-41.jar");
    }

    @Test public void checkFlagsAnythingThatCouldReachAnotherServer() throws Exception {
        Workspace ws = new Workspace(root());
        Path dir = TestServers.create(ws, "test1", "paper-1.21.11-41.jar");
        assertTrue(TestServers.check(dir).toString(), TestServers.check(dir).isEmpty());
        String props = Files.readString(dir.resolve("server.properties"))
                .replace("server-ip=127.0.0.1", "server-ip=0.0.0.0").replace("enable-rcon=false", "enable-rcon=true");
        Files.writeString(dir.resolve("server.properties"), props);
        Files.createDirectories(dir.resolve("config"));
        Files.writeString(dir.resolve("config/paper-global.yml"), "proxies:\n  velocity:\n    enabled: true\n    secret: hunter2\n");
        Files.writeString(dir.resolve("spigot.yml"), "settings:\n  bungeecord: true\n");
        List<String> problems = TestServers.check(dir);
        assertEquals(problems.toString(), 4, problems.size());
        assertTrue(problems.toString(), String.join("\n", problems).contains("server-ip"));
    }

    @Test public void startCommandUsesJava21AndAHeapCap() throws Exception {
        Path dir = TestServers.create(new Workspace(root()), "test1", "paper-1.21.11-41.jar");
        Path java = tmp.getRoot().toPath().resolve("jdk21");
        List<String> cmd = TestServers.startCommand(java, dir, 3072);
        assertEquals(List.of(java.resolve("bin").resolve(JavaLocator.javaExe()).toString(), "-Xms1024M", "-Xmx3072M",
                "-jar", "paper-1.21.11-41.jar", "--nogui"), cmd);
    }

    @Test(expected = WorkbenchException.class) public void startRefusesWithoutTheEula() throws Exception {
        Path dir = TestServers.create(new Workspace(root()), "test1", "paper-1.21.11-41.jar");
        TestServers.requireReady(dir);
    }

    @Test public void eulaAcceptedMakesItReady() throws Exception {
        Path dir = TestServers.create(new Workspace(root()), "test1", "paper-1.21.11-41.jar");
        TestServers.acceptEula(dir);
        TestServers.requireReady(dir);
        assertTrue(Files.readString(dir.resolve("eula.txt")).contains("eula=true"));
    }
}
