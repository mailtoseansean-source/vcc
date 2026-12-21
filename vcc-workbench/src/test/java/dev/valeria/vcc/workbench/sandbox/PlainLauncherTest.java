package dev.valeria.vcc.workbench.sandbox;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class PlainLauncherTest {
    private static LaunchSpec spec(String script) {
        return new LaunchSpec(List.of("sh", "-c", script), Path.of("/tmp"), Map.of("X", "1"), Limits.BUILD, "vcc.test", List.of(Path.of("/tmp")), List.of(), false);
    }

    @Test public void runsAndReportsItIsNotASandbox() throws Exception {
        Proc p = new PlainLauncher().launch(spec("echo hi $X; exit 3"));
        String out = new String(p.output().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(p.waitFor(Duration.ofSeconds(10)));
        assertEquals("hi 1\n", out);
        assertEquals(3, p.exitCode());
        assertTrue(p.enforcement(), p.enforcement().startsWith("NONE"));
        p.close();
    }

    @Test public void killEndsChildrenToo() throws Exception {
        Proc p = new PlainLauncher().launch(spec("sleep 60 & echo $!; wait"));
        long child = Long.parseLong(new java.io.BufferedReader(new java.io.InputStreamReader(p.output())).readLine().trim());
        p.kill();
        assertTrue(p.waitFor(Duration.ofSeconds(10)));
        Thread.sleep(300);
        // A killed child can linger as a zombie in containers without an init that reaps; a zombie has no command.
        assertFalse(ProcessHandle.of(child).map(h -> h.isAlive() && h.info().command().isPresent()).orElse(false));
        p.close();
    }
}
