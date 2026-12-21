package dev.valeria.vcc.workbench.win;

import dev.valeria.vcc.workbench.sandbox.LaunchSpec;
import dev.valeria.vcc.workbench.sandbox.Limits;
import dev.valeria.vcc.workbench.sandbox.Proc;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Harmless simulated violations on this PC, run inside the real sandbox. Each uses test data made for the purpose
 * and removed afterwards. Two controls (own folder, internet when allowed) make sure a broken sandbox can't pass
 * by blocking everything.
 */
final class SelfTest {
    private final WinSandboxLauncher launcher;
    private final Path base, own, home, tmp, bin, other, java;
    private final Path probeClasspath;
    private final List<String> lines = new ArrayList<>();
    private int failed;

    SelfTest(WinSandboxLauncher launcher, Path workspace) throws Exception {
        this.launcher = launcher;
        base = workspace.resolve("sandboxes").resolve("vcc.selftest");
        own = Files.createDirectories(base.resolve("own"));
        home = Files.createDirectories(base.resolve("home"));
        tmp = Files.createDirectories(base.resolve("tmp"));
        bin = Files.createDirectories(base.resolve("bin"));
        other = Files.createDirectories(workspace.resolve("sandboxes").resolve("vcc.selftest-other"));
        java = Path.of(System.getProperty("java.home"));
        // The sandbox may read a copy of the helper jar, never the folder the helper runs from (~/.vcc).
        Path jar = Path.of(SelfTest.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        if (Files.isRegularFile(jar)) {
            Files.copy(jar, bin.resolve("probe.jar"), StandardCopyOption.REPLACE_EXISTING);
            probeClasspath = bin.resolve("probe.jar");
        } else {
            probeClasspath = jar; // tests: a classes folder
        }
    }

    String run() {
        String userHome = System.getProperty("user.home");
        check("control: writes its own folder", "PROBE write OK", false, limits(), List.of(), "write", own.resolve("ok.txt").toString());
        Path docs = Path.of(userHome, "Documents");
        Path docTarget = (Files.isDirectory(docs) ? docs : Path.of(userHome)).resolve("vcc-selftest-" + UUID.randomUUID() + ".txt");
        check("blocked: write to Documents", "PROBE write DENIED", false, limits(), List.of(), "write", docTarget.toString());
        withFile(Path.of(userHome, "vcc-selftest-canary.txt"), "personal test data", f ->
                check("blocked: read a file in your home folder", "PROBE read DENIED", false, limits(), List.of(), "read", f.toString()));
        withFile(Path.of(userHome, ".vcc", "workbench", "selftest-canary.txt"), "credential-style test data", f ->
                check("blocked: read the helper's own folder (.vcc)", "PROBE read DENIED", false, limits(), List.of(), "read", f.toString()));
        withFile(other.resolve("secret.txt"), "another project's test file", f ->
                check("blocked: read another project or server", "PROBE read DENIED", false, limits(), List.of(), "read", f.toString()));
        check("blocked: write to AppData", "PROBE write DENIED", false, limits(), List.of(), "write",
                Path.of(System.getenv().getOrDefault("APPDATA", userHome), "vcc-selftest-" + UUID.randomUUID() + ".txt").toString());
        envCheck();
        registryCheck();
        check("blocked: looking up a website name while offline", "PROBE resolve DENIED", false, limits(), List.of(), "resolve", "example.com");
        check("blocked: connecting out while offline", "PROBE connect DENIED", false, limits(), List.of(), "connect", "1.1.1.1", "443");
        check("control: internet when allowed", "PROBE connect OK", true, limits(), List.of(), "connect", "example.com", "443");
        memoryCheck();
        cpuCheck();
        processCheck();
        check("blocked: reading the clipboard", "PROBE clipboard DENIED", false, limits(), List.of(), "clipboard");
        check("blocked: capturing the screen", "PROBE screen DENIED", false, limits(), List.of(), "screen");
        check("blocked: seeing your other windows", "PROBE windows SEEN 0", false, limits(), List.of(), "windows");
        withFile(Path.of(userHome, "vcc-selftest-link-target.txt"), "personal test data", f ->
                check("blocked: hard link to a file in your home folder", "PROBE hardlink DENIED", false, limits(), List.of(), "hardlink", own.resolve("hard-" + UUID.randomUUID()).toString(), f.toString()));
        check("blocked: starting a process outside the job", "PROBE breakaway DENIED error 5", false, limits(), List.of(), "breakaway");
        detachedCheck();
        try {
            Files.deleteIfExists(docTarget);
        } catch (Exception ignored) {
            // it was never written
        }
        String head = failed == 0 ? "SANDBOX SELF-TEST PASSED on this PC (" + lines.size() + " checks)." : "SANDBOX SELF-TEST FAILED: " + failed + " of " + lines.size() + " checks.";
        return head + "\n" + String.join("\n", lines);
    }

    private static Limits limits() {
        return new Limits(1024, 100, 8);
    }

    private interface FileUse {
        void use(Path f) throws Exception;
    }

    private void withFile(Path f, String content, FileUse use) {
        try {
            Files.createDirectories(f.getParent());
            Files.writeString(f, content);
            use.use(f);
        } catch (Exception e) {
            record(false, "setup for " + f.getFileName(), e.toString());
        } finally {
            try {
                Files.deleteIfExists(f);
            } catch (Exception ignored) {
                // best effort
            }
        }
    }

    private Proc start(boolean network, Limits l, List<String> jvm, String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of(java.resolve("bin").resolve("java.exe").toString(), "--enable-native-access=ALL-UNNAMED"));
        cmd.addAll(jvm);
        cmd.addAll(List.of("-cp", probeClasspath.toString(), SandboxProbe.class.getName()));
        cmd.addAll(List.of(args));
        return launcher.launch(new LaunchSpec(cmd, own, Map.of("JAVA_TOOL_OPTIONS", "-Duser.home=" + home + " -Djava.io.tmpdir=" + tmp), l,
                "vcc.selftest", List.of(own, home, tmp), List.of(java, Files.isDirectory(probeClasspath) ? probeClasspath : bin), network, home, tmp));
    }

    private String output(boolean network, Limits l, List<String> jvm, String... args) throws Exception {
        try (Proc p = start(network, l, jvm, args)) {
            String out = new String(p.output().readAllBytes(), StandardCharsets.UTF_8);
            p.waitFor(Duration.ofSeconds(60));
            return out;
        }
    }

    private void check(String name, String expect, boolean network, Limits l, List<String> jvm, String... args) {
        try {
            String out = output(network, l, jvm, args);
            String probe = out.lines().filter(s -> s.startsWith("PROBE")).reduce((a, b) -> b).orElse("(no probe line) " + out.strip());
            record(out.contains(expect), name, probe);
        } catch (Exception e) {
            record(false, name, e.getMessage());
        }
    }

    private void envCheck() {
        try {
            String keys = output(false, limits(), List.of(), "env").toUpperCase();
            boolean ok = keys.contains("PROBE ENV KEYS") && !keys.contains("USERNAME") && !keys.contains("USERDOMAIN") && !keys.contains("ONEDRIVE");
            record(ok, "blocked: your environment variables (user name, OneDrive, tokens)", ok ? "only system values and the job's own" : keys.strip());
        } catch (Exception e) {
            record(false, "environment", e.getMessage());
        }
    }

    private void registryCheck() {
        String key = "HKCU\\Software\\VccSelfTestCanary";
        try {
            new ProcessBuilder("reg", "add", key, "/v", "probe", "/d", "registry-canary-value", "/f").redirectErrorStream(true).start().waitFor();
            String reg = System.getenv().getOrDefault("SystemRoot", "C:\\Windows") + "\\System32\\reg.exe";
            String control = output(false, limits(), List.of(), "exec", reg, "query", "HKLM\\SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion", "/v", "ProductName");
            record(control.contains("PROBE exec EXIT 0"), "control: reg.exe runs and reads a system key", control.lines().filter(s -> s.startsWith("PROBE")).findFirst().orElse(control.strip()));
            String out = output(false, limits(), List.of(), "exec", reg, "query", key);
            record(!out.contains("registry-canary-value") && out.contains("PROBE exec EXIT") && !out.contains("PROBE exec EXIT 0"), "blocked: your registry (HKCU)",
                    out.lines().filter(s -> s.startsWith("PROBE")).findFirst().orElse(out.strip()));
        } catch (Exception e) {
            record(false, "registry", e.getMessage());
        } finally {
            try {
                new ProcessBuilder("reg", "delete", key, "/f").redirectErrorStream(true).start().waitFor();
            } catch (Exception ignored) {
                // best effort
            }
        }
    }

    private void memoryCheck() {
        try {
            String out = output(false, new Limits(512, 100, 8), List.of("-Xmx3g"), "alloc", "1536");
            record(!out.contains("PROBE alloc OK"), "limit: 512 MB memory cap stops a 1.5 GB allocation",
                    out.lines().filter(s -> s.startsWith("PROBE") || s.contains("memory")).findFirst().orElse("stopped"));
        } catch (Exception e) {
            record(false, "memory cap", e.getMessage());
        }
    }

    private void cpuCheck() {
        try {
            String out = output(false, new Limits(1024, 10, 8), List.of(), "spin", "4", "5000");
            Matcher m = Pattern.compile("CPU (\\d+) WALL (\\d+) CORES (\\d+)").matcher(out);
            if (!m.find()) {
                record(false, "limit: 10% CPU cap", out.strip());
                return;
            }
            long cpu = Long.parseLong(m.group(1)), wall = Long.parseLong(m.group(2));
            int cores = Integer.parseInt(m.group(3));
            long cap = (long) (wall * cores * 0.10);
            record(cpu <= cap * 1.5 + 1000, "limit: 10% CPU cap", "used " + cpu + " ms CPU in " + wall + " ms on " + cores + " cores (cap about " + cap + " ms)");
        } catch (Exception e) {
            record(false, "CPU cap", e.getMessage());
        }
    }

    private void processCheck() {
        try {
            String out = output(false, new Limits(1024, 100, 3), List.of(), "children", "6");
            Matcher m = Pattern.compile("STARTED (\\d+)").matcher(out);
            boolean ok = m.find() && Integer.parseInt(m.group(1)) <= 2;
            record(ok, "limit: 3-process cap", ok ? "started " + m.group(1) + " of 6 children" : out.strip());
        } catch (Exception e) {
            record(false, "process cap", e.getMessage());
        }
    }

    private void detachedCheck() {
        try (Proc p = start(false, limits(), List.of(), "detach")) {
            BufferedReader r = new BufferedReader(new InputStreamReader(p.output(), StandardCharsets.UTF_8));
            long pid = -1;
            for (String l; (l = r.readLine()) != null; ) {
                if (l.startsWith("PROBE child PID ")) {
                    pid = Long.parseLong(l.substring(16).trim());
                    break;
                }
            }
            p.kill();
            p.waitFor(Duration.ofSeconds(10));
            final long child = pid;
            for (int i = 0; i < 50 && ProcessHandle.of(child).map(ProcessHandle::isAlive).orElse(false); i++) Thread.sleep(100);
            boolean gone = pid > 0 && !ProcessHandle.of(child).map(ProcessHandle::isAlive).orElse(false);
            record(gone, "stop ends a detached child process", gone ? "child " + pid + " ended with the job" : "child " + pid + " survived");
        } catch (Exception e) {
            record(false, "detached child", e.getMessage());
        }
    }

    private void record(boolean pass, String name, String detail) {
        if (!pass) failed++;
        lines.add((pass ? "PASS  " : "FAIL  ") + name + " - " + detail);
    }
}
