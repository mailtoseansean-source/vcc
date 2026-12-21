package dev.valeria.vcc.workbench.sandbox;

import dev.valeria.vcc.workbench.WorkbenchException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * No sandbox: an ordinary child process. Only for tests and for running the helper off Windows with
 * --allow-unsandboxed. Kill ends descendants it can see; it can't stop a process that detached.
 */
public final class PlainLauncher implements Launcher {
    @Override public Proc launch(LaunchSpec spec) throws WorkbenchException, IOException {
        spec.check();
        ProcessBuilder pb = new ProcessBuilder(spec.command()).directory(spec.dir().toFile()).redirectErrorStream(true);
        pb.environment().putAll(spec.env());
        Process p = pb.start();
        return new Proc() {
            @Override public InputStream output() { return p.getInputStream(); }
            @Override public OutputStream input() { return p.getOutputStream(); }
            @Override public boolean waitFor(Duration max) throws InterruptedException { return p.waitFor(max.toMillis(), TimeUnit.MILLISECONDS); }
            @Override public int exitCode() { return p.exitValue(); }
            @Override public long pid() { return p.pid(); }
            @Override public void kill() {
                List<ProcessHandle> tree = p.toHandle().descendants().toList();
                tree.forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
                for (ProcessHandle c : tree) {
                    try {
                        c.onExit().get(5, TimeUnit.SECONDS);
                    } catch (Exception ignored) {
                        // gone or unkillable; nothing more to do from here
                    }
                }
            }
            @Override public String enforcement() { return "NONE: plain process, no sandbox and no hard limits"; }
            @Override public void close() { /* nothing held */ }
        };
    }

    @Override public String describe() {
        return "NONE (plain processes, test mode): no sandbox, no hard limits";
    }
}
