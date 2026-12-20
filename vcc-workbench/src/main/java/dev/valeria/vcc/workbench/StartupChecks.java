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

    /** True only when whoami exited 0 and shows Medium (S-1-16-8192) or Low (S-1-16-4096) integrity and not High or System. */
    public static boolean integrityOk(int exitCode, String whoamiGroupsOutput) {
        if (exitCode != 0 || isElevated(whoamiGroupsOutput)) return false;
        return whoamiGroupsOutput.contains("S-1-16-8192") || whoamiGroupsOutput.contains("S-1-16-4096");
    }

    /** Why this folder can't be the workspace, or empty. */
    public static Optional<String> rootProblem(java.nio.file.Path root) {
        java.nio.file.Path real;
        try {
            real = root.toRealPath();
        } catch (IOException e) {
            return Optional.of("The workspace folder " + root + " doesn't exist.");
        }
        if (!java.nio.file.Files.isDirectory(real)) return Optional.of(root + " isn't a folder.");
        if (real.getParent() == null) return Optional.of("A whole drive can't be the workspace; use a folder like C:\\Users\\mailt\\VCC.");
        java.nio.file.Path home = java.nio.file.Path.of(System.getProperty("user.home")).toAbsolutePath().normalize();
        if (real.equals(home)) return Optional.of("Your whole user folder can't be the workspace; use a folder inside it.");
        for (String env : new String[]{"SystemRoot", "ProgramFiles", "ProgramFiles(x86)", "ProgramData"}) {
            String v = System.getenv(env);
            if (v != null && real.startsWith(java.nio.file.Path.of(v))) return Optional.of("A system folder can't be the workspace.");
        }
        return Optional.empty();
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

    /** On Windows: true unless %SystemRoot%\\System32\\whoami.exe proves Medium or Low integrity. Fails closed. */
    public static boolean currentProcessElevated() {
        if (!Workspace.isWindows()) return false;
        String sys = System.getenv("SystemRoot");
        if (sys == null) return true;
        try {
            Process pr = new ProcessBuilder(sys + "\\System32\\whoami.exe", "/groups").redirectErrorStream(true).start();
            String out = new String(pr.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!pr.waitFor(10, TimeUnit.SECONDS)) return true;
            return !integrityOk(pr.exitValue(), out);
        } catch (IOException | InterruptedException e) {
            return true;
        }
    }
}
