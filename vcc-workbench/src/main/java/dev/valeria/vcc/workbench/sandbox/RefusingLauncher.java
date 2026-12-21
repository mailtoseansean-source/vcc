package dev.valeria.vcc.workbench.sandbox;

import dev.valeria.vcc.workbench.WorkbenchException;

/** Used when the sandbox can't be set up: every launch is refused (fail closed), with the reason. */
public final class RefusingLauncher implements Launcher {
    private final String reason;

    public RefusingLauncher(String reason) {
        this.reason = reason;
    }

    @Override public Proc launch(LaunchSpec spec) throws WorkbenchException {
        throw new WorkbenchException("Nothing can run: the sandbox isn't available (" + reason + "). The helper never runs jobs without it.");
    }

    @Override public String describe() {
        return "UNAVAILABLE, so every job is refused: " + reason;
    }
}
