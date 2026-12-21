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

    /** One line for workbench_status. */
    String describe();
}
