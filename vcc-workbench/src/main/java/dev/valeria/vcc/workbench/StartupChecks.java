package dev.valeria.vcc.workbench;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/** Checks done once at startup: not elevated, and started by the Claude app. */
public final class StartupChecks {
    private StartupChecks() {}

    /** True when {@code whoami /groups} shows High (S-1-16-12288) or System (S-1-16-16384) integrity. */
    public static boolean isElevated(String whoamiGroupsOutput) {
        return whoamiGroupsOutput.contains("S-1-16-12288") || whoamiGroupsOutput.contains("S-1-16-16384");
    }

    /** True when any ancestor's executable file name contains "claude". */
    public static boolean hasClaudeAncestor(List<String> ancestorCommands) {
        for (String c : ancestorCommands) {
            String file = c.replace('\\', '/');
            file = file.substring(file.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
            if (file.contains("claude")) return true;
        }
        return false;
    }

    public static Optional<String> refuseReason(boolean elevated, boolean claudeAncestor, boolean allowAnyParent) {
        if (elevated) {
            return Optional.of("The VCC workbench refuses to run as administrator. Start the Claude app normally (not \"Run as administrator\").");
        }
        if (!claudeAncestor && !allowAnyParent) {
            return Optional.of("The VCC workbench only runs when the Claude app starts it.");
        }
        return Optional.empty();
    }

    /** Executable paths of up to {@code depth} ancestors of this process. */
    public static List<String> ancestorCommands(int depth) {
        List<String> out = new ArrayList<>();
        Optional<ProcessHandle> p = ProcessHandle.current().parent();
        for (int i = 0; i < depth && p.isPresent(); i++) {
            p.get().info().command().ifPresent(out::add);
            p = p.get().parent();
        }
        return out;
    }

    /** Runs {@code whoami /groups} on Windows; elsewhere nothing to check. */
    public static boolean currentProcessElevated() {
        if (!Workspace.isWindows()) return false;
        try {
            Process pr = new ProcessBuilder("whoami", "/groups").redirectErrorStream(true).start();
            String out = new String(pr.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            pr.waitFor(10, TimeUnit.SECONDS);
            return isElevated(out);
        } catch (IOException | InterruptedException e) {
            // Can't tell: treat as elevated, so the helper fails closed.
            return true;
        }
    }
}
