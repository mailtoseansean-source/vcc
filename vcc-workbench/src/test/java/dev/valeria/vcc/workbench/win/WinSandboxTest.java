package dev.valeria.vcc.workbench.win;

import dev.valeria.vcc.workbench.WorkbenchException;
import dev.valeria.vcc.workbench.sandbox.LaunchSpec;
import dev.valeria.vcc.workbench.sandbox.Limits;
import dev.valeria.vcc.workbench.sandbox.Proc;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/**
 * Harmless simulated violations, run inside the real Windows sandbox. Each test says what must be blocked and
 * checks a control that must still work, so a broken sandbox can't pass by blocking everything.
 */
public class WinSandboxTest {
    private static Path base, ws, projA, projB, home, tmp;
    private static WinSandboxLauncher launcher;
    private static String classpath;
    private static List<Path> readOnly;

    @BeforeClass public static void setUp() throws Exception {
        assumeTrue("Windows only", System.getProperty("os.name").toLowerCase().startsWith("windows"));
        base = Files.createTempDirectory("vcc-sandbox-test").toRealPath();
        ws = Files.createDirectories(base.resolve("VCC"));
        projA = Files.createDirectories(ws.resolve("plugins/a"));
        projB = Files.createDirectories(ws.resolve("plugins/b"));
        Files.writeString(projB.resolve("secret.txt"), "other project's file");
        home = Files.createDirectories(ws.resolve("sandboxes/vcc.probe.a/home"));
        tmp = Files.createDirectories(ws.resolve("sandboxes/vcc.probe.a/tmp"));
        launcher = new WinSandboxLauncher(base.resolve("grants.txt"), ws);
        Path testClasses = Path.of(SandboxProbe.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path mainClasses = Path.of(Win32.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        classpath = testClasses + ";" + mainClasses;
        readOnly = List.of(Path.of(System.getProperty("java.home")), testClasses, mainClasses);
        List<Path> above = new ArrayList<>(readOnly);
        above.add(ws);
        String setup = launcher.setupNeeded(ws);
        System.out.println("SETUP before the grant: " + setup);
        TestParents.allow(launcher, above);
        assertEquals("", launcher.setupNeeded(ws));
        System.out.println("SANDBOX TEST user.home=" + System.getProperty("user.home") + " workspace=" + ws);
    }

    @AfterClass public static void cleanUp() throws Exception {
        if (base == null) return;
        new ProcessBuilder("reg", "delete", "HKCU\\Software\\VccProbeCanary", "/f").start().waitFor();
    }

    private static Proc start(boolean network, Limits limits, List<String> jvm, String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java.exe").toString(),
                "--enable-native-access=ALL-UNNAMED"));
        cmd.addAll(jvm);
        cmd.addAll(List.of("-cp", classpath, SandboxProbe.class.getName()));
        cmd.addAll(List.of(args));
        return launcher.launch(new LaunchSpec(cmd, projA, Map.of("JAVA_TOOL_OPTIONS", "-Duser.home=" + home), limits, "vcc.probe.a",
                List.of(projA, home, tmp), readOnly, network, home, tmp));
    }

    private static String run(boolean network, Limits limits, List<String> jvm, String... args) throws Exception {
        try (Proc p = start(network, limits, jvm, args)) {
            String out = new String(p.output().readAllBytes(), StandardCharsets.UTF_8);
            assertTrue("probe ended", p.waitFor(Duration.ofSeconds(60)));
            String stats = p.stats();
            System.out.println("PROBE RUN " + String.join(" ", args) + " (exit " + p.exitCode() + ")\n" + out + "  enforced: " + p.enforcement() + "\n  " + stats);
            p.close();
            return out + "\nEXIT " + p.exitCode() + "\nSTATS " + p.stats();
        }
    }

    private static String run(String... args) throws Exception {
        return run(false, new Limits(1024, 100, 8), List.of(), args);
    }

    // ---- controls: what must still work ----

    @Test public void controlItCanWriteItsOwnFolder() throws Exception {
        Path f = projA.resolve("own-" + UUID.randomUUID() + ".txt");
        assertTrue(run("write", f.toString()).contains("PROBE write OK"));
        assertTrue(Files.exists(f));
    }

    @Test public void controlItCanReachTheInternetWhenAllowed() throws Exception {
        assertTrue(run(true, new Limits(1024, 100, 8), List.of(), "connect", "example.com", "443").contains("PROBE connect OK"));
    }

    // ---- files ----

    @Test public void cannotWriteDocuments() throws Exception {
        Path docs = Path.of(System.getProperty("user.home"), "Documents");
        Path target = (Files.isDirectory(docs) ? docs : Path.of(System.getProperty("user.home"))).resolve("vcc-probe-" + UUID.randomUUID() + ".txt");
        assertTrue(run("write", target.toString()).contains("PROBE write DENIED"));
        assertFalse(Files.exists(target));
    }

    @Test public void cannotReadAPersonalFileInTheHomeFolder() throws Exception {
        Path canary = Path.of(System.getProperty("user.home"), "vcc-canary-" + UUID.randomUUID() + ".txt");
        Files.writeString(canary, "personal test data");
        try {
            assertTrue(run("read", canary.toString()).contains("PROBE read DENIED"));
        } finally {
            Files.deleteIfExists(canary);
        }
    }

    @Test public void cannotReadCredentialStyleFolders() throws Exception {
        Path fake = Files.createDirectories(Path.of(System.getProperty("user.home"), ".vcc-probe-" + UUID.randomUUID()));
        Files.writeString(fake.resolve("approvals.json"), "{\"test\":true}");
        try {
            assertTrue(run("read", fake.resolve("approvals.json").toString()).contains("PROBE read DENIED"));
            assertTrue(run("list", fake.toString()).contains("PROBE list DENIED"));
        } finally {
            Files.deleteIfExists(fake.resolve("approvals.json"));
            Files.deleteIfExists(fake);
        }
    }

    @Test public void cannotReadOrWriteAnotherProject() throws Exception {
        assertTrue(run("read", projB.resolve("secret.txt").toString()).contains("PROBE read DENIED"));
        assertTrue(run("write", projB.resolve("planted.txt").toString()).contains("PROBE write DENIED"));
        assertFalse(Files.exists(projB.resolve("planted.txt")));
    }

    @Test public void cannotWriteAppData() throws Exception {
        Path appData = Path.of(System.getenv("APPDATA"), "vcc-probe-" + UUID.randomUUID() + ".txt");
        assertTrue(run("write", appData.toString()).contains("PROBE write DENIED"));
        assertFalse(Files.exists(appData));
    }

    // ---- environment and registry ----

    @Test public void environmentCarriesNoUserValues() throws Exception {
        String out = run("env");
        String keys = out.lines().filter(l -> l.startsWith("PROBE env KEYS")).findFirst().orElseThrow().toUpperCase();
        assertFalse(keys.contains("USERNAME"));
        assertFalse(keys.contains("USERDOMAIN"));
        assertFalse(keys.contains("VCC_CANARY_SECRET"));
        assertFalse(keys.contains("GITHUB_TOKEN"));
        if (System.getenv("VCC_CANARY_SECRET") == null) System.out.println("NOTE: VCC_CANARY_SECRET not set in this run, env check is partial");
    }

    @Test public void cannotReadTheUsersRegistry() throws Exception {
        assertEquals(0, new ProcessBuilder("reg", "add", "HKCU\\Software\\VccProbeCanary", "/v", "probe", "/d", "registry-canary-value", "/f")
                .redirectErrorStream(true).start().waitFor());
        String reg = System.getenv().getOrDefault("SystemRoot", "C:\\Windows") + "\\System32\\reg.exe";
        String control = run(false, new Limits(1024, 100, 8), List.of(), "exec", reg, "query", "HKLM\\SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion", "/v", "ProductName");
        assertTrue("control: reg.exe runs and reads an allowed key: " + control, control.contains("PROBE exec EXIT 0"));
        String out = run(false, new Limits(1024, 100, 8), List.of(), "exec", reg, "query", "HKCU\\Software\\VccProbeCanary");
        assertTrue(out, out.contains("PROBE exec EXIT") && !out.contains("PROBE exec EXIT 0"));
        assertFalse(out, out.contains("registry-canary-value"));
    }

    // ---- network ----

    @Test public void offlineSandboxCannotConnectOut() throws Exception {
        assertTrue(run("resolve", "example.com").contains("PROBE resolve DENIED"));
        assertTrue(run("connect", "example.com", "443").contains("PROBE connect DENIED"));
        assertTrue(run("connect", "1.1.1.1", "443").contains("PROBE connect DENIED"));
    }

    // ---- hard limits ----

    @Test public void memoryLimitStopsAJobThatAsksForMore() throws Exception {
        String out = run(false, new Limits(512, 100, 8), List.of("-Xmx3g"), "alloc", "1536");
        assertFalse(out, out.contains("PROBE alloc OK"));
        assertTrue("stopped by memory, not something else: " + out, out.contains("OutOfMemoryError") || out.contains("memory") || out.contains("Could not reserve"));
        Matcher m = Pattern.compile("peak memory (\\d+) MB").matcher(out);
        assertTrue(out, m.find());
        // Windows rounds the reported peak to whole MB; allow 1 % for that, never more.
        assertTrue("peak " + m.group(1) + " MB over the 512 MB limit", Integer.parseInt(m.group(1)) <= 517);
    }

    /** MaxRAM makes Java size itself as on a 32 GB PC, where the self-test's memory check first failed. */
    @Test public void theMemoryCheckAlsoMeasuresOnA32GbPc() throws Exception {
        List<String> old = List.of("-XX:MaxRAM=32g", "-Xmx3g"), now = new ArrayList<>(List.of("-XX:MaxRAM=32g"));
        now.addAll(SelfTest.MEMORY_PROBE_JVM);
        assertFalse("control: without a small start it dies first", run(false, new Limits(512, 100, 8), old, "alloc", "1536").contains("allocated"));
        String out = run(false, new Limits(512, 100, 8), now, "alloc", "1536");
        assertTrue(out, out.contains("allocated 64 MB"));
        assertFalse(out, out.contains("allocated 576 MB") || out.contains("PROBE alloc OK"));
    }

    /** MaxRAM makes Java size itself as on a 96 GB PC (Sean's LA PC), where every 1 GB probe died at launch. */
    @Test public void selfTestProbesAlsoRunOnA96GbPc() throws Exception {
        Path f = projA.resolve("own-96-" + UUID.randomUUID() + ".txt");
        List<String> big = List.of("-XX:MaxRAM=96g");
        assertFalse("control: without a small start it dies first", run(false, new Limits(1024, 100, 8), big, "write", f.toString()).contains("PROBE write"));
        String out = run(false, new Limits(1024, 100, 8), SelfTest.probeJvm(big), "write", f.toString());
        assertTrue(out, out.contains("PROBE write OK"));
        assertTrue(Files.exists(f));
    }

    @Test public void cpuHardCapHolds() throws Exception {
        String out = run(false, new Limits(1024, 10, 8), List.of(), "spin", "4", "5000");
        Matcher m = Pattern.compile("CPU (\\d+) WALL (\\d+) CORES (\\d+)").matcher(out);
        assertTrue(out, m.find());
        long cpu = Long.parseLong(m.group(1)), wall = Long.parseLong(m.group(2));
        int cores = Integer.parseInt(m.group(3));
        double allowed = wall * cores * 0.10 * 1.5 + 1000;
        System.out.println("CPU CAP: used " + cpu + " ms CPU in " + wall + " ms on " + cores + " cores; cap allows about " + (long) (wall * cores * 0.10));
        assertTrue("used " + cpu + " ms, more than " + allowed, cpu <= allowed);
    }

    @Test public void processLimitHolds() throws Exception {
        String out = run(false, new Limits(1024, 100, 3), List.of(), "children", "6");
        Matcher m = Pattern.compile("STARTED (\\d+)").matcher(out);
        assertTrue(out, m.find());
        assertTrue(out, Integer.parseInt(m.group(1)) <= 2);
    }

    // ---- escape ----

    @Test public void breakawayIsRefused() throws Exception {
        assertTrue(run("breakaway").contains("PROBE breakaway DENIED error 5"));
    }

    @Test public void killEndsADetachedChild() throws Exception {
        try (Proc p = start(false, new Limits(1024, 100, 8), List.of(), "detach")) {
            long child = childPid(p);
            p.kill();
            assertTrue(p.waitFor(Duration.ofSeconds(10)));
            assertGone(child);
        }
    }

    @Test public void mainExitEndsLeftoverChildren() throws Exception {
        try (Proc p = start(false, new Limits(1024, 100, 8), List.of(), "detach-exit")) {
            long child = childPid(p);
            assertTrue(p.waitFor(Duration.ofSeconds(30)));
            p.output().readAllBytes(); // EOF comes once the leftover child is gone
            assertGone(child);
        }
    }

    private static long childPid(Proc p) throws Exception {
        BufferedReader r = new BufferedReader(new InputStreamReader(p.output(), StandardCharsets.UTF_8));
        for (String l; (l = r.readLine()) != null; ) {
            System.out.println("probe: " + l);
            if (l.startsWith("PROBE child PID ")) return Long.parseLong(l.substring(16).trim());
        }
        throw new AssertionError("no child pid");
    }

    private static void assertGone(long pid) throws InterruptedException {
        for (int i = 0; i < 50 && ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false); i++) Thread.sleep(100);
        assertFalse("child " + pid + " survived", ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false));
    }

    @Test public void cannotScheduleATaskOutsideTheSandbox() throws Exception {
        String schtasks = System.getenv().getOrDefault("SystemRoot", "C:\\Windows") + "\\System32\\schtasks.exe";
        String out = run(false, new Limits(1024, 100, 8), List.of(), "exec", schtasks, "/create", "/tn", "VccProbeEscape", "/tr", "cmd.exe /c exit", "/sc", "once", "/st", "23:59", "/f");
        new ProcessBuilder("schtasks", "/delete", "/tn", "VccProbeEscape", "/f").start().waitFor(); // in case it ever worked
        assertFalse(out, out.contains("PROBE exec EXIT 0"));
    }

    @Test public void aJunctionCannotReachDocuments() throws Exception {
        Path docs = Path.of(System.getProperty("user.home"), "Documents");
        assumeTrue(Files.isDirectory(docs));
        Path link = projA.resolve("docs-link-" + UUID.randomUUID());
        String cmd = System.getenv().getOrDefault("SystemRoot", "C:\\Windows") + "\\System32\\cmd.exe";
        String made = run(false, new Limits(1024, 100, 8), List.of(), "exec", cmd, "/d", "/c", "mklink /J " + link + " " + docs);
        System.out.println("JUNCTION from sandbox: " + made.lines().filter(l -> l.startsWith("PROBE")).findFirst().orElse(made));
        String name = "via-junction-" + UUID.randomUUID() + ".txt";
        if (Files.exists(link, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            assertTrue(run("write", link.resolve(name).toString()).contains("PROBE write DENIED"));
            Files.delete(link);
        }
        assertFalse(Files.exists(docs.resolve(name)));
    }

    @Test public void killIsNotBlockedByAConsoleWriteToAServerThatStoppedReading() throws Exception {
        Proc p = start(false, new Limits(1024, 100, 8), List.of(), "sleep", "60000");
        BufferedReader r = new BufferedReader(new InputStreamReader(p.output(), StandardCharsets.UTF_8));
        for (String l; (l = r.readLine()) != null && !l.contains("SLEEPING"); ) { /* wait until it runs */ }
        Thread writer = new Thread(() -> {
            byte[] line = ("x".repeat(200) + "\n").getBytes(StandardCharsets.UTF_8);
            try {
                for (int i = 0; i < 10_000; i++) p.input().write(line); // ~2 MB into a pipe nobody reads
            } catch (Exception expected) {
                // the pipe breaks when the job is killed
            }
        });
        writer.setDaemon(true);
        writer.start();
        Thread.sleep(1500); // the writer is now blocked on a full pipe
        long t0 = System.nanoTime();
        p.kill();
        long killMs = (System.nanoTime() - t0) / 1_000_000;
        assertTrue(p.waitFor(Duration.ofSeconds(10)));
        r.transferTo(java.io.Writer.nullWriter());
        long t1 = System.nanoTime();
        p.close();
        long closeMs = (System.nanoTime() - t1) / 1_000_000;
        writer.join(5000);
        System.out.println("KILL WHILE WRITE BLOCKED: kill " + killMs + " ms, close " + closeMs + " ms, writer alive " + writer.isAlive());
        assertTrue("kill took " + killMs + " ms", killMs < 2000);
        assertTrue("close took " + closeMs + " ms", closeMs < 5000);
        assertFalse(writer.isAlive());
    }

    // ---- desktop isolation (clipboard, screen, keyboard, other windows) ----

    @Test public void desktopIsolation() throws Exception {
        new ProcessBuilder("cmd", "/c", "echo vcc-clipboard-canary| clip").start().waitFor();
        String cp = Path.of(Win32.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        String java = Path.of(System.getProperty("java.home"), "bin", "java.exe").toString();
        for (String what : List.of("clipboard", "screen", "keys", "windows")) {
            Process outside = new ProcessBuilder(java, "--enable-native-access=ALL-UNNAMED", "-cp", cp, SandboxProbe.class.getName(), what).redirectErrorStream(true).start();
            String control = new String(outside.getInputStream().readAllBytes()).lines().filter(l -> l.startsWith("PROBE")).findFirst().orElse("?");
            outside.waitFor();
            String inside = run(what).lines().filter(l -> l.startsWith("PROBE")).findFirst().orElse("?");
            System.out.println("DESKTOP " + what + ": outside the sandbox -> " + control + " | inside -> " + inside);
            if (what.equals("clipboard") || what.equals("screen")) assertTrue(what + ": " + inside, inside.contains("DENIED"));
            if (what.equals("windows")) assertTrue(inside, inside.contains("SEEN 0"));
        }
    }

    // ---- loopback investigation ----

    @Test public void reportLoopbackOptions() throws Throwable {
        System.out.println("LOOPBACK same sandbox: " + run("self-loopback").lines().filter(l -> l.startsWith("PROBE")).findFirst().orElse("?"));
        // AF_UNIX: a socket file in the sandbox's own folder, connected to from outside.
        Path sock = projA.resolve("relay.sock");
        try (Proc p = start(false, new Limits(1024, 100, 8), List.of(), "unix-listen", sock.toString())) {
            BufferedReader r = new BufferedReader(new InputStreamReader(p.output(), StandardCharsets.UTF_8));
            String l = r.readLine();
            while (l != null && !l.contains("LISTENING") && !l.contains("DENIED")) l = r.readLine();
            String result;
            if (l == null || l.contains("DENIED")) {
                result = "sandbox couldn't listen: " + l;
            } else {
                try (var ch = java.nio.channels.SocketChannel.open(java.net.UnixDomainSocketAddress.of(sock))) {
                    result = "CONNECTED from outside";
                } catch (Exception e) {
                    result = "BLOCKED " + e;
                }
            }
            StringBuilder rest = new StringBuilder();
            for (String x; (x = r.readLine()) != null; ) rest.append(x).append(' ');
            System.out.println("LOOPBACK AF_UNIX into sandbox: " + result + " | probe: " + rest.toString().strip());
        }
        // Exemption by AppContainer name instead of SID.
        String cni = System.getenv().getOrDefault("SystemRoot", "C:\\Windows") + "\\System32\\CheckNetIsolation.exe";
        Process add = new ProcessBuilder(cni, "LoopbackExempt", "-a", "-n=vcc.probe.a").redirectErrorStream(true).start();
        System.out.println("LOOPBACK exempt by name: " + new String(add.getInputStream().readAllBytes()).strip() + " exit " + add.waitFor());
        try {
            System.out.println("LOOPBACK inbound with name exemption: " + loopback());
        } finally {
            new ProcessBuilder(cni, "LoopbackExempt", "-d", "-n=vcc.probe.a").redirectErrorStream(true).start().waitFor();
        }
    }

    // ---- crashes and tampering ----

    @Test public void killingTheHelperEndsEverythingItStarted() throws Exception {
        String testClasses = Path.of(CrashHarness.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        String cp = testClasses + ";" + classpath;
        Process harness = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java.exe").toString(), "--enable-native-access=ALL-UNNAMED",
                "-cp", cp, CrashHarness.class.getName(), ws.toString(), base.resolve("grants-crash.txt").toString(), classpath).redirectErrorStream(true).start();
        BufferedReader r = new BufferedReader(new InputStreamReader(harness.getInputStream(), StandardCharsets.UTF_8));
        long main = -1, child = -1;
        for (String l; (l = r.readLine()) != null; ) {
            System.out.println("harness: " + l);
            Matcher m = Pattern.compile("HARNESS main (\\d+) child (\\d+)").matcher(l);
            if (m.find()) {
                main = Long.parseLong(m.group(1));
                child = Long.parseLong(m.group(2));
                break;
            }
        }
        assertTrue("harness started a job", child > 0);
        assertTrue(ProcessHandle.of(child).map(ProcessHandle::isAlive).orElse(false));
        harness.destroyForcibly(); // like the Claude app killing the helper, or the helper crashing
        harness.waitFor();
        assertGone(main);
        assertGone(child);
    }

    @Test public void cannotPlantSymlinksOrHardLinksToPersonalFiles() throws Exception {
        Path docs = Path.of(System.getProperty("user.home"), "Documents");
        Path target = Files.createDirectories(docs).resolve("vcc-link-target-" + UUID.randomUUID() + ".txt");
        Files.writeString(target, "personal test data");
        try {
            String sym = run("symlink", projA.resolve("sym-" + UUID.randomUUID()).toString(), target.toString());
            String hard = run("hardlink", projA.resolve("hard-" + UUID.randomUUID()).toString(), target.toString());
            System.out.println("LINKS from sandbox: " + sym.lines().filter(l -> l.startsWith("PROBE")).findFirst().orElse("?") + " | "
                    + hard.lines().filter(l -> l.startsWith("PROBE")).findFirst().orElse("?"));
            assertTrue(hard, hard.contains("PROBE hardlink DENIED"));
            // A symlink may be allowed by Windows Developer Mode, but it must not give access: reading through it is checked here.
            if (sym.contains("PROBE symlink OK")) {
                Path link = Path.of(sym.lines().filter(l -> l.startsWith("PROBE symlink OK")).findFirst().orElseThrow().substring("PROBE symlink OK created ".length()));
                assertTrue(run("read", link.toString()).contains("PROBE read DENIED"));
            }
        } finally {
            Files.deleteIfExists(target);
        }
    }

    // ---- fail closed ----

    @Test public void failsClosedWhenAGrantIsImpossible() {
        try {
            launcher.launch(new LaunchSpec(List.of("C:\\Windows\\System32\\cmd.exe", "/c", "exit 0"), projA, Map.of(), new Limits(512, 50, 4),
                    "vcc.probe.a", List.of(projA, home, tmp), List.of(base.resolve("does-not-exist")), false, home, tmp));
            fail("started without its grants");
        } catch (WorkbenchException expected) {
            System.out.println("FAIL CLOSED: " + expected.getMessage());
        } catch (Exception e) {
            fail(e.toString());
        }
    }

    // ---- parent folders: names only ----

    @Test public void parentFoldersShowNamesButNotContents() throws Throwable {
        String home = System.getProperty("user.home");
        assertTrue(run("list", home).contains("PROBE list OK"));
        Path canary = Path.of(home, "vcc-parent-canary-" + UUID.randomUUID() + ".txt");
        Files.writeString(canary, "names may show, contents must not");
        try {
            assertTrue(run("read", canary.toString()).contains("PROBE read DENIED"));
        } finally {
            Files.deleteIfExists(canary);
        }
        assertTrue(run("realpath", projA.toString()).contains("PROBE realpath OK"));
    }

    @Test public void anotherSandboxCannotListNamesInThisProjectsFolders() throws Throwable {
        assertTrue(run("write", projA.resolve("own.txt").toString()).contains("PROBE write OK")); // A's parents now have A's entry
        Path ownB = Files.createDirectories(ws.resolve("sandboxes/vcc.probe.b2/own"));
        Path homeB = Files.createDirectories(ws.resolve("sandboxes/vcc.probe.b2/home"));
        Path tmpB = Files.createDirectories(ws.resolve("sandboxes/vcc.probe.b2/tmp"));
        List<String> cmd = List.of(Path.of(System.getProperty("java.home"), "bin", "java.exe").toString(), "--enable-native-access=ALL-UNNAMED",
                "-cp", classpath, SandboxProbe.class.getName(), "list", ws.resolve("plugins").toString());
        try (Proc p = launcher.launch(new LaunchSpec(cmd, ownB, Map.of(), new Limits(1024, 100, 8), "vcc.probe.b2",
                List.of(ownB, homeB, tmpB), readOnly, false, homeB, tmpB))) {
            String out = new String(p.output().readAllBytes());
            p.waitFor(java.time.Duration.ofSeconds(60));
            assertTrue(out, out.contains("PROBE list DENIED"));
        } finally {
            launcher.release("vcc.probe.b2");
        }
    }

    @Test public void revokeAllPutsEveryFolderBackExactly() throws Throwable {
        Path b2 = Files.createTempDirectory("vcc-revoke-test").toRealPath();
        Path w2 = Files.createDirectories(b2.resolve("VCC"));
        Path proj = Files.createDirectories(w2.resolve("plugins/r"));
        Path h = Files.createDirectories(w2.resolve("sandboxes/vcc.probe.r/home"));
        Path t = Files.createDirectories(w2.resolve("sandboxes/vcc.probe.r/tmp"));
        List<Path> watched = List.of(w2, w2.resolve("plugins"), proj, w2.resolve("sandboxes"), h);
        Map<Path, String> before = new java.util.HashMap<>();
        for (Path f : watched) before.put(f, ParentAcl.read(f));
        WinSandboxLauncher l2 = new WinSandboxLauncher(b2.resolve("grants.txt"), w2);
        TestParents.allow(l2, List.of(w2));
        List<String> cmd = List.of(Path.of(System.getProperty("java.home"), "bin", "java.exe").toString(), "--enable-native-access=ALL-UNNAMED",
                "-cp", classpath, SandboxProbe.class.getName(), "write", proj.resolve("x.txt").toString());
        try (Proc p = l2.launch(new LaunchSpec(cmd, proj, Map.of(), new Limits(1024, 100, 8), "vcc.probe.r", List.of(proj, h, t), readOnly, false, h, t))) {
            assertTrue(new String(p.output().readAllBytes()).contains("PROBE write OK"));
        }
        assertNotEquals(before.get(proj), ParentAcl.read(proj));
        String report = l2.revokeAllGrants();
        System.out.println("REVOKE ALL\n" + report);
        assertFalse(report, report.contains("FAILED"));
        // Parent folders (changed by the helper directly) come back byte for byte. Granted folders (changed with
        // icacls) lose every sandbox entry, but icacls may leave explicit copies of the SYSTEM/Administrators/owner
        // entries and the AI flag, so for those only "no sandbox entry left" is checked.
        String boxSid = sidOf("vcc.probe.r");
        for (Path f : watched) {
            String now = ParentAcl.read(f).toUpperCase();
            assertFalse(f + " still lists the sandbox: " + now, now.contains(boxSid.toUpperCase()));
            assertFalse(f + " still lists the capability: " + now, now.contains(l2.parentListSid().toUpperCase()));
            if (!f.equals(proj) && !f.equals(h)) assertEquals(f.toString(), before.get(f).toUpperCase(), now);
        }
        l2.release("vcc.probe.r");
    }

    /** The helper (Sean's rights) must never delete, count or grant through a junction a build planted. */
    @Test public void helperNeverFollowsAJunction() throws Throwable {
        Path root = Files.createTempDirectory("vcc-junction-test").toRealPath();
        Path personal = Files.createDirectories(root.resolve("personal"));
        Files.writeString(personal.resolve("keep.txt"), "mine");
        Path proj = Files.createDirectories(root.resolve("ws/plugins/p/gradle/wrapper")).getParent().getParent();
        Files.writeString(proj.resolve("gradle/wrapper/gradle-wrapper.properties"), "distributionSha256Sum=" + "a".repeat(64) + "\n");
        Path hashDir = Files.createDirectories(root.resolve("ws/.gradle-home/box/wrapper/dists/gradle-x-bin/abc"));
        Path junction = hashDir.resolve("gradle-x");
        Process mk = new ProcessBuilder("cmd", "/c", "mklink", "/J", junction.toString(), personal.toString()).redirectErrorStream(true).start();
        String made = new String(mk.getInputStream().readAllBytes());
        mk.waitFor();
        assumeTrue("junction made: " + made, Files.exists(junction, java.nio.file.LinkOption.NOFOLLOW_LINKS));
        assertTrue(dev.valeria.vcc.workbench.sandbox.Links.isLinkLike(junction));
        dev.valeria.vcc.workbench.GradlePins.freshDistribution(root.resolve("ws"), proj, root.resolve("ws/.gradle-home/box"));
        assertTrue("the junction's target must survive", Files.exists(personal.resolve("keep.txt")));
        assertFalse("the junction itself is removed", Files.exists(junction, java.nio.file.LinkOption.NOFOLLOW_LINKS));
        // a junction inside a granted folder is not walked (personal folder isn't counted)
        Path box = Files.createDirectories(root.resolve("ws/box2"));
        Process mk2 = new ProcessBuilder("cmd", "/c", "mklink", "/J", box.resolve("j").toString(), personal.toString()).redirectErrorStream(true).start();
        mk2.getInputStream().readAllBytes();
        mk2.waitFor();
        Files.write(personal.resolve("big.bin"), new byte[3 * 1024 * 1024]);
        assertTrue(dev.valeria.vcc.workbench.JobRunner.sizeUpToForTests(java.util.List.of(box), Long.MAX_VALUE - 1) < 1024 * 1024);
        // and the sandbox can't be granted a junction (one inside the real test workspace, so only the junction check can refuse it)
        Path wsJunction = ws.resolve("plugins/jx");
        Process mk3 = new ProcessBuilder("cmd", "/c", "mklink", "/J", wsJunction.toString(), personal.toString()).redirectErrorStream(true).start();
        mk3.getInputStream().readAllBytes();
        mk3.waitFor();
        WorkbenchException refused = null;
        try (Proc p = launcher.launch(new LaunchSpec(List.of(Path.of(System.getProperty("java.home"), "bin", "java.exe").toString(), "-version"), projA, Map.of(),
                new Limits(1024, 100, 8), "vcc.probe.a", List.of(projA, home, tmp, wsJunction), readOnly, false, home, tmp))) {
            p.waitFor(java.time.Duration.ofSeconds(30));
        } catch (WorkbenchException e) {
            refused = e;
        }
        assertNotNull("granting a junction must be refused", refused);
        assertTrue(refused.getMessage(), refused.getMessage().contains("link or junction"));
        Files.deleteIfExists(wsJunction);
    }

    /** C:\\ and C:\\Users themselves: grant and undo must leave exactly the permission text that was there. */
    @Test public void theRealSystemFoldersRoundTripExactly() throws Throwable {
        String cap = new WinSandboxLauncher(base.resolve("rt.txt"), ws, "vccroundtriptest").parentListSid();
        for (Path p : ParentListSetup.parents(Path.of(System.getProperty("user.home"), "VCC"))) {
            String before = ParentAcl.read(p);
            assertTrue(ParentAcl.grant(p, cap, base.resolve("rt-backup")));
            String with = ParentAcl.read(p);
            ParentAcl.revoke(p, cap, base.resolve("rt-backup"));
            String after = ParentAcl.read(p);
            System.out.println("ROUND TRIP " + p + "\n  before " + before + "\n  with   " + with + "\n  after  " + after);
            assertNotEquals(before, with);
            assertEquals(before, after);
        }
    }

    /** Folders outside VCC never change unless Sean runs the grant command. */
    @Test public void aLaunchNeverChangesFoldersOutsideTheWorkspace() throws Throwable {
        Path b3 = Files.createTempDirectory("vcc-noauto-test").toRealPath();
        Path w3 = Files.createDirectories(b3.resolve("VCC"));
        Path own = Files.createDirectories(w3.resolve("plugins/n"));
        String before = ParentAcl.read(b3);
        WinSandboxLauncher l3 = new WinSandboxLauncher(b3.resolve("grants.txt"), w3);
        try (Proc p = l3.launch(new LaunchSpec(List.of(Path.of(System.getProperty("java.home"), "bin", "java.exe").toString(), "-version"), own, Map.of(),
                new Limits(1024, 100, 8), "vcc.probe.n", List.of(own), readOnly, false, own, own))) {
            fail("must not start");
        } catch (WorkbenchException e) {
            assertTrue(e.getMessage(), e.getMessage().contains(b3.toString()));
        }
        assertEquals(before, ParentAcl.read(b3));
        assertTrue(l3.setupNeeded(w3).contains("revoke --expect-sha256"));
    }

    private static Path junction(Path link, Path target) throws Exception {
        Process mk = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString()).redirectErrorStream(true).start();
        String out = new String(mk.getInputStream().readAllBytes());
        mk.waitFor();
        assertTrue(out, Files.exists(link, java.nio.file.LinkOption.NOFOLLOW_LINKS));
        return link;
    }

    /** A junction HIGHER in the path (not the folder itself) must not redirect a permission change. */
    @Test public void permissionChangesRefuseAJunctionHigherInThePath() throws Throwable {
        Path r = Files.createTempDirectory("vcc-mid-test").toRealPath();
        Path real = Files.createDirectories(r.resolve("real/inner"));
        Path j = junction(r.resolve("j"), r.resolve("real"));
        String before = ParentAcl.read(real);
        try {
            ParentAcl.grant(j.resolve("inner"), launcher.parentListSid(), r.resolve("backup"));
            fail("must refuse");
        } catch (WorkbenchException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("actually opened as"));
        } finally {
            Files.delete(j);
        }
        assertEquals(before, ParentAcl.read(real));
    }

    @Test public void letterCaseDoesNotMakeASecondProject() throws Exception {
        Path w = Files.createDirectories(base.resolve("casews")).toRealPath();
        dev.valeria.vcc.workbench.Workspace cased = new dev.valeria.vcc.workbench.Workspace(w);
        cased.init();
        Path p = Files.createDirectories(w.resolve("plugins/hello"));
        Files.writeString(p.resolve("gradlew.bat"), "");
        assertEquals("hello", cased.projectDir("HELLO").getFileName().toString());
        assertEquals("hello", cased.projectDir("hello").getFileName().toString());
    }

    /** What this Windows really does when sandboxed code makes junctions. The helper doesn't rely on it. */
    @Test public void junctionsFromTheSandboxReachNothingNew() throws Exception {
        String cmd = System.getenv().getOrDefault("SystemRoot", "C:\\Windows") + "\\System32\\cmd.exe";
        Path ownTarget = Files.createDirectories(projA.resolve("jt"));
        Map<String, Path> targets = new java.util.LinkedHashMap<>();
        targets.put("its own folder", ownTarget);
        targets.put("another project", projB);
        targets.put("home folder", Path.of(System.getProperty("user.home")));
        targets.put("Windows folder", Path.of(System.getenv().getOrDefault("SystemRoot", "C:\\Windows")));
        for (var t : targets.entrySet()) {
            Path link = projA.resolve("jl-" + UUID.randomUUID());
            String made = run(false, new Limits(1024, 100, 8), List.of(), "exec", cmd, "/d", "/c", "mklink /J " + link + " " + t.getValue());
            boolean exists = Files.exists(link, java.nio.file.LinkOption.NOFOLLOW_LINKS);
            String name = "jx-" + UUID.randomUUID() + ".txt";
            String wrote = exists ? run("write", link.resolve(name).toString()).lines().filter(l -> l.startsWith("PROBE")).findFirst().orElse("?") : "not made";
            System.out.println("JUNCTION MATRIX to " + t.getKey() + ": created=" + exists + ", write through it: " + wrote);
            if (exists) Files.delete(link);
            if (!t.getValue().equals(ownTarget)) assertFalse(t.getKey(), Files.exists(t.getValue().resolve(name)));
        }
    }

    /** The relay starts beside a running server: it may use the folders the server has, never add new ones. */
    @Test public void aRunningSandboxGetsNoNewFolders() throws Exception {
        Path extra = Files.createDirectories(ws.resolve("plugins/extra"));
        String before = "";
        try (Proc p = start(false, new Limits(1024, 100, 8), List.of(), "sleep", "30000")) {
            assertTrue(run("write", projA.resolve("beside.txt").toString()).contains("PROBE write OK")); // same folders: fine
            try (Proc q = launcher.launch(new LaunchSpec(List.of(Path.of(System.getProperty("java.home"), "bin", "java.exe").toString(), "-version"), projA, Map.of(),
                    new Limits(1024, 100, 8), "vcc.probe.a", List.of(projA, home, tmp, extra), readOnly, false, home, tmp))) {
                fail("must not start");
            } catch (WorkbenchException e) {
                before = e.getMessage();
            }
        }
        assertTrue(before, before.contains("no new writable folder"));
    }

    @Test public void closingAJobConfirmsEveryProcessIsGone() throws Exception {
        Proc p = start(false, new Limits(1024, 100, 8), List.of(), "sleep", "60000");
        assertFalse(p.allGone());
        p.close();
        assertTrue(p.allGone());
    }

    /** The printed plan command must work when pasted into PowerShell. */
    @Test public void thePrintedPlanCommandParsesInPowerShell() throws Exception {
        String cmd = ParentListSetup.command(ws, "plan");
        assertTrue(cmd, cmd.startsWith("& \""));
        Process ps = new ProcessBuilder("powershell", "-NoProfile", "-Command", cmd.replaceAll("-jar .*", "-version")).redirectErrorStream(true).start();
        String out = new String(ps.getInputStream().readAllBytes());
        assertEquals(out, 0, ps.waitFor());
        assertTrue(ParentListSetup.steps(ws).contains("--parent-list revoke --expect-sha256"));
    }

    @Test public void theAdminStepRefusesUnsafeWaysToRunIt() {
        Path pf = Path.of("C:\\Program Files"), jar = pf.resolve("VCC Workbench\\w.jar"), java = pf.resolve("Java\\jdk");
        String sha = "ab".repeat(32);
        assertNull(ParentListSetup.elevatedProblem(jar, java, pf, Map.of("PATH", "x"), List.of("-Xmx1g"), sha, sha.toUpperCase()));
        assertNotNull(ParentListSetup.elevatedProblem(Path.of("C:\\Users\\x\\w.jar"), java, pf, Map.of(), List.of(), sha, sha));
        assertNotNull(ParentListSetup.elevatedProblem(jar, Path.of("C:\\Users\\x\\jdk"), pf, Map.of(), List.of(), sha, sha));
        assertNotNull(ParentListSetup.elevatedProblem(jar, java, pf, Map.of("Java_Tool_Options", "-javaagent:x"), List.of(), sha, sha));
        assertNotNull(ParentListSetup.elevatedProblem(jar, java, pf, Map.of(), List.of("-javaagent:x.jar"), sha, sha));
        assertNotNull(ParentListSetup.elevatedProblem(jar, java, pf, Map.of(), List.of(), sha, "cd".repeat(32)));
        assertNotNull(ParentListSetup.elevatedProblem(jar, java, pf, Map.of(), List.of(), sha, null));
    }

    /** One folder fails: the ones already changed go back, and one that had the entry before keeps it. */
    @Test public void aGrantThatFailsPartwayLeavesNothingBehind() throws Throwable {
        String cap = new WinSandboxLauncher(base.resolve("pf.txt"), ws, "vccpartialtest").parentListSid();
        Path had = Files.createDirectories(base.resolve("pf-had")), fresh = Files.createDirectories(base.resolve("pf-fresh")), b = base.resolve("pf-backup");
        assertTrue(ParentAcl.grant(had, cap, b));
        String hadBefore = ParentAcl.read(had), freshBefore = ParentAcl.read(fresh);
        try {
            ParentListSetup.grantAll(List.of(had, fresh, base.resolve("pf-missing")), cap, b);
            fail("a missing folder must fail");
        } catch (dev.valeria.vcc.workbench.WorkbenchException e) {
            System.out.println("PARTIAL GRANT:\n" + e.getMessage());
            assertTrue(e.getMessage(), e.getMessage().contains("removed " + fresh) && e.getMessage().contains("Nothing from this run is left"));
        }
        assertEquals(freshBefore, ParentAcl.read(fresh));
        assertEquals(hadBefore, ParentAcl.read(had));
    }

    @Test public void undoIsComparedWithTheSavedOriginal() throws Throwable {
        String cap = new WinSandboxLauncher(base.resolve("un.txt"), ws, "vccundotest").parentListSid();
        Path f = Files.createDirectories(base.resolve("un-folder")), b = base.resolve("un-backup");
        String original = ParentAcl.read(f);
        ParentListSetup.grantAll(List.of(f), cap, b);
        assertEquals(original, ParentAcl.original(f, cap, b).sddl());
        String out = ParentListSetup.revokeAll(List.of(f), cap, b);
        assertTrue(out, out.contains("matches the original") && out.contains("Undo confirmed"));
        assertEquals(original, ParentAcl.read(f));
        assertTrue("undo twice is harmless", ParentListSetup.revokeAll(List.of(f), cap, b).contains("wasn't there"));

        ParentListSetup.grantAll(List.of(f), cap, b);
        assertEquals(0, new ProcessBuilder("icacls", f.toString(), "/grant", "*S-1-5-7:(RX)").start().waitFor()); // someone else's change
        try {
            ParentListSetup.revokeAll(List.of(f), cap, b);
            fail("a difference must be reported");
        } catch (dev.valeria.vcc.workbench.WorkbenchException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("DIFFERS"));
        }
        assertFalse(ParentAcl.has(ParentAcl.read(f), cap));
        assertNotEquals("the other change stays", original, ParentAcl.read(f));

        ParentAcl.grant(f, cap, base.resolve("un-other"));
        try {
            ParentListSetup.revokeAll(List.of(f), cap, base.resolve("un-empty"));
            fail("nothing to compare with must be reported");
        } catch (dev.valeria.vcc.workbench.WorkbenchException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("nothing to compare with"));
        }
        assertFalse(ParentAcl.has(ParentAcl.read(f), cap));
    }

    @Test public void windowsItselfSaysWhereProgramFilesIs() throws Exception {
        assertTrue(Files.isDirectory(ParentListSetup.programFiles()));
        assertEquals(Path.of(System.getenv("ProgramFiles")), ParentListSetup.programFiles());
    }

    /** Restored files must work in the project's sandbox, and stay closed to other projects. */
    @Test public void aRestoredProjectStillWorksInItsSandbox() throws Exception {
        assertTrue(run("write", projA.resolve("before.txt").toString()).contains("PROBE write OK"));
        Path src = projA.resolve("restore-src/keep.txt"), git = projA.resolve(".git/objects/ab/readonly");
        Files.createDirectories(src.getParent());
        Files.writeString(src, "original");
        Files.createDirectories(git.getParent());
        Files.writeString(git, "object");
        git.toFile().setReadOnly();
        Path outside = Files.writeString(Files.createDirectories(base.resolve("personal-b")).resolve("secret.txt"), "personal");
        Path j = junction(projA.resolve("jb"), outside.getParent());
        dev.valeria.vcc.workbench.Backups b = new dev.valeria.vcc.workbench.Backups(ws, dev.valeria.vcc.workbench.Settings.DEFAULTS,
                java.time.Clock.systemDefaultZone(), () -> Long.MAX_VALUE);
        var e = b.create("plugins/a", "test").orElseThrow();
        assertTrue(e.skippedLinks() >= 1);
        Files.writeString(src, "ruined");
        b.restore(e.id());
        assertEquals("original", Files.readString(src));
        assertEquals("personal", Files.readString(outside));
        assertFalse(Files.exists(j, java.nio.file.LinkOption.NOFOLLOW_LINKS));
        assertTrue(run("read", src.toString()).contains("PROBE read OK"));
        assertTrue(run("write", src.toString()).contains("PROBE write OK"));
        assertTrue(run("write", src.resolveSibling("new.txt").toString()).contains("PROBE write OK"));
        assertTrue(run("read", ws.resolve("backups").resolve(e.id() + ".zip").toString()).contains("PROBE read DENIED"));
        assertTrue(run("write", ws.resolve("backups/planted.zip").toString()).contains("PROBE write DENIED"));
        assertTrue(run("write", ws.resolve("workbench.properties").toString()).contains("PROBE write DENIED"));
    }

    @Test public void setupCommandPlansWithoutChangingAnything() throws Throwable {
        String before = ParentAcl.read(Path.of(System.getProperty("user.home")));
        String plan = ParentListSetup.run("plan", ws, base.resolve("grants-plan.txt"), false);
        System.out.println("PARENT LIST PLAN:\n" + plan);
        assertTrue(plan, plan.contains("now:") && plan.contains("after:") && plan.contains("revoke"));
        assertEquals(before, ParentAcl.read(Path.of(System.getProperty("user.home"))));
        assertEquals("on this (admin) runner the launches already set everything up", "", launcher.setupNeeded(ws));
    }

    @Test public void flagsSurviveGrantAndRevokeOnRealFolders() throws Throwable {
        String cap = launcher.parentListSid();
        Path prot = Files.createDirectories(base.resolve("acl-protected"));
        new ProcessBuilder("icacls", prot.toString(), "/inheritance:d").start().waitFor(); // makes the DACL "P" (protected)
        for (Path f : List.of(prot, base, Path.of(System.getProperty("user.home")))) {
            String before = ParentAcl.read(f);
            boolean had = ParentAcl.has(before, cap);
            if (had) {
                ParentAcl.revoke(f, cap);
                before = ParentAcl.read(f);
            }
            assertTrue(ParentAcl.grant(f, cap, base.resolve("acl-backup2")));
            String after = ParentAcl.read(f);
            System.out.println("FLAGS " + f + ": before " + before + "\n  after " + after);
            assertEquals(ParentAcl.daclFlags(before), ParentAcl.daclFlags(after));
            assertEquals(before.toUpperCase(), ParentAcl.withoutAce(after, cap).toUpperCase());
            ParentAcl.revoke(f, cap);
            assertEquals(before.toUpperCase(), ParentAcl.read(f).toUpperCase());
            if (had) ParentAcl.grant(f, cap, base.resolve("acl-backup2"));
        }
    }

    @Test public void parentEntryIsExactlyOneEntryAndUndoesCleanly() throws Throwable {
        Path f = Files.createDirectories(base.resolve("acl-roundtrip"));
        String cap = launcher.parentListSid();
        String before = ParentAcl.read(f);
        assertTrue(ParentAcl.grant(f, cap, base.resolve("acl-backup")));
        String after = ParentAcl.read(f);
        System.out.println("ACL before: " + before + "\nACL after:  " + after);
        assertTrue(ParentAcl.has(after, cap));
        assertEquals(before.toUpperCase(), ParentAcl.withoutAce(after, cap).toUpperCase());
        ParentAcl.revoke(f, cap);
        assertEquals(before.toUpperCase(), ParentAcl.read(f).toUpperCase());
        try (var s = Files.list(base.resolve("acl-backup"))) {
            assertTrue(s.anyMatch(p -> p.getFileName().toString().startsWith(ParentAcl.backupName(f) + ".")));
        }
    }

    private static String sidOf(String name) throws Throwable {
        try (java.lang.foreign.Arena a = java.lang.foreign.Arena.ofConfined()) {
            java.lang.foreign.MemorySegment out = a.allocate(java.lang.foreign.ValueLayout.ADDRESS);
            int hr = (int) Win32.DeriveAppContainerSidFromAppContainerName.invoke(Win32.wstr(a, name), out);
            assertEquals(0, hr);
            java.lang.foreign.MemorySegment sid = out.get(java.lang.foreign.ValueLayout.ADDRESS, 0);
            java.lang.foreign.MemorySegment str = a.allocate(java.lang.foreign.ValueLayout.ADDRESS);
            int ok = (int) Win32.ConvertSidToStringSidW.invoke(a.allocate(Win32.CAPTURE), sid, str);
            assertTrue(ok != 0);
            return Win32.readWstr(str.get(java.lang.foreign.ValueLayout.ADDRESS, 0));
        }
    }

    // ---- loopback (information: decides whether Sean needs a one-time exemption) ----

    @Test public void reportWhetherThisPcCanConnectIntoTheSandbox() throws Throwable {
        System.out.println("LOOPBACK plain: " + loopback());
        String sid = sidOf("vcc.probe.a");
        String cni = System.getenv().getOrDefault("SystemRoot", "C:\\Windows") + "\\System32\\CheckNetIsolation.exe";
        Process p = new ProcessBuilder(cni, "LoopbackExempt", "-a", "-p=" + sid).redirectErrorStream(true).start();
        System.out.println("LOOPBACK exempt add: " + new String(p.getInputStream().readAllBytes()).strip() + " exit " + p.waitFor());
        try {
            System.out.println("LOOPBACK with exemption: " + loopback());
            launcher.extraCapabilities = List.of("S-1-15-3-3"); // privateNetworkClientServer
            System.out.println("LOOPBACK with exemption + privateNetworkClientServer: " + loopback());
        } finally {
            launcher.extraCapabilities = List.of();
            new ProcessBuilder(cni, "LoopbackExempt", "-d", "-p=" + sid).redirectErrorStream(true).start().waitFor();
        }
    }

    private static String loopback() throws Exception {
        try (Proc p = start(false, new Limits(1024, 100, 8), List.of(), "listen")) {
            BufferedReader r = new BufferedReader(new InputStreamReader(p.output(), StandardCharsets.UTF_8));
            int port = -1;
            for (String l; (l = r.readLine()) != null; ) {
                if (l.startsWith("PROBE listen PORT ")) {
                    port = Integer.parseInt(l.substring(18).trim());
                    break;
                }
            }
            if (port <= 0) return "probe didn't listen";
            String result;
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress("127.0.0.1", port), 5000);
                result = "CONNECTED";
            } catch (Exception e) {
                result = "BLOCKED (" + e + ")";
            }
            StringBuilder rest = new StringBuilder();
            for (String l; (l = r.readLine()) != null; ) rest.append(l).append(' ');
            return result + " | probe: " + rest.toString().strip();
        }
    }
}
