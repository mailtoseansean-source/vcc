package dev.valeria.vcc.workbench.win;

import dev.valeria.vcc.workbench.sandbox.LaunchSpec;
import dev.valeria.vcc.workbench.sandbox.Limits;
import dev.valeria.vcc.workbench.sandbox.Proc;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Stands in for the helper in a crash test: starts a sandboxed job whose child detaches, prints both pids, then
 * waits to be killed. args: workspace grants-file classpath
 */
public final class CrashHarness {
    public static void main(String[] a) throws Exception {
        Path ws = Path.of(a[0]);
        Path own = Files.createDirectories(ws.resolve("plugins/crash"));
        Path home = Files.createDirectories(ws.resolve("sandboxes/vcc.probe.crash/home"));
        Path tmp = Files.createDirectories(ws.resolve("sandboxes/vcc.probe.crash/tmp"));
        WinSandboxLauncher l = new WinSandboxLauncher(Path.of(a[1]), ws);
        List<Path> ro = new java.util.ArrayList<>(List.of(Path.of(System.getProperty("java.home"))));
        for (String part : a[2].split(";")) ro.add(Path.of(part));
        List<Path> above = new java.util.ArrayList<>(ro);
        above.add(ws);
        TestParents.allow(l, above);
        Proc p = l.launch(new LaunchSpec(List.of(Path.of(System.getProperty("java.home"), "bin", "java.exe").toString(), "--enable-native-access=ALL-UNNAMED",
                "-cp", a[2], SandboxProbe.class.getName(), "detach"), own, Map.of("JAVA_TOOL_OPTIONS", "-Duser.home=" + home + " -Djava.io.tmpdir=" + tmp),
                new Limits(1024, 100, 8), "vcc.probe.crash", List.of(own, home, tmp), ro, false, home, tmp));
        BufferedReader r = new BufferedReader(new InputStreamReader(p.output(), StandardCharsets.UTF_8));
        for (String line; (line = r.readLine()) != null; ) {
            if (line.startsWith("PROBE child PID ")) {
                System.out.println("HARNESS main " + p.pid() + " child " + line.substring(16).trim());
                System.out.flush();
                break;
            }
        }
        Thread.sleep(600_000);
    }
}
