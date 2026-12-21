package dev.valeria.vcc.workbench.sandbox;

import dev.valeria.vcc.workbench.WorkbenchException;

import java.io.IOException;

/** Starts processes. Must fail closed: if a limit or restriction can't be applied, nothing starts. */
public interface Launcher {
    Proc launch(LaunchSpec spec) throws WorkbenchException, IOException;

    /** Runs harmless simulated violations inside the real sandbox and reports each result. */
    default String selfTest(java.nio.file.Path workspace) throws Exception {
        return "No sandbox self-test here: " + describe();
    }

    /** Anything Sean has to set up once before jobs can start, or "" when nothing is needed. */
    /** Called after the last job in a sandbox ends: removes anything the sandbox kept outside the workspace. */
    default void release(String sandboxName) {
    }

    /** Called at helper start: removes what earlier sandboxes left behind (for example after a crash). */
    default void cleanupStale(java.nio.file.Path workspace) {
    }

    default String setupNeeded(java.nio.file.Path workspace) {
        return "";
    }

    /** One line for workbench_status. */
    String describe();
}
