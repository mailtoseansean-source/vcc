package dev.valeria.vcc.workbench.win;

import dev.valeria.vcc.workbench.WorkbenchException;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The one-time setup for parent folders Sean doesn't own (C:\ and C:\Users), as a command he runs himself in an
 * administrator terminal: java -jar vcc-workbench.jar --root VCC --parent-list plan|grant|revoke.
 * plan changes nothing and prints the exact before/after permission text for every parent of the workspace.
 */
public final class ParentListSetup {
    private ParentListSetup() {}

    static List<Path> parents(Path root) {
        List<Path> out = new ArrayList<>();
        for (Path p = root.toAbsolutePath().normalize().getParent(); p != null; p = p.getParent()) out.add(p);
        return out;
    }

    /** Folders above the workspace that still lack the entry. */
    static List<Path> missing(Path root, String capSid) throws Throwable {
        List<Path> out = new ArrayList<>();
        for (Path p : parents(root)) if (!ParentAcl.has(ParentAcl.read(p), capSid)) out.add(p);
        return out;
    }

    /** SHA-256 of the jar this code runs from, or "" when running from classes (tests). */
    static String ownJarSha() throws Exception {
        Path jar = ownJar();
        return jar == null ? "" : dev.valeria.vcc.workbench.BuildFingerprint.sha256(java.nio.file.Files.readAllBytes(jar));
    }

    static Path ownJar() throws Exception {
        Path jar = Path.of(ParentListSetup.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        return java.nio.file.Files.isRegularFile(jar) ? jar : null;
    }

    /**
     * Before changing anything as administrator: the helper must run from a folder only administrators can change
     * (under Program Files), and its jar must match the SHA-256 Sean was given. A jar in his user folder could have
     * been swapped by any program he runs, and running that as administrator would hand it full control.
     */
    static void checkElevatedCopy(String expectSha) throws Exception {
        Path jar = ownJar();
        if (jar == null) throw new WorkbenchException("grant must run from the helper jar.");
        String pf = System.getenv("ProgramFiles");
        if (pf == null || !jar.toRealPath().startsWith(Path.of(pf).toRealPath())) {
            throw new WorkbenchException("grant only runs from a copy of the helper under " + pf + " (only administrators can change files there). This one is at " + jar + ". Nothing was changed.");
        }
        // The Java that runs this must be admin-only too, and nothing may load extra code into it before main().
        Path javaHome = Path.of(System.getProperty("java.home")).toRealPath();
        if (!javaHome.startsWith(Path.of(pf).toRealPath())) {
            throw new WorkbenchException("As administrator, use a Java installed under " + pf + ", not " + javaHome + ". Nothing was changed.");
        }
        for (String v : List.of("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS", "CLASSPATH")) {
            String val = System.getenv(v);
            if (val != null && !val.isBlank()) {
                throw new WorkbenchException("The environment variable " + v + " is set, so other code could run inside this administrator command. "
                        + "Open a new administrator terminal, run: set " + v + "=   and try again. Nothing was changed.");
            }
        }
        for (String arg : java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments()) {
            String l = arg.toLowerCase(java.util.Locale.ROOT);
            if (l.startsWith("-javaagent") || l.startsWith("-agentlib") || l.startsWith("-agentpath") || l.startsWith("-xbootclasspath")
                    || l.startsWith("--patch-module") || l.startsWith("-djava.system.class.loader")) {
                throw new WorkbenchException("Java was started with " + arg + ", which can run other code. Run it without that. Nothing was changed.");
            }
        }
        String sha = ownJarSha();
        if (expectSha == null || !sha.equalsIgnoreCase(expectSha.strip())) {
            throw new WorkbenchException("The helper jar's SHA-256 is " + sha + ", which doesn't match --expect-sha256 " + expectSha + ". Nothing was changed.");
        }
    }

    public static String run(String mode, Path root, Path grantsFile, boolean elevated) throws Throwable {
        return run(mode, root, grantsFile, elevated, null);
    }

    public static String run(String mode, Path root, Path grantsFile, boolean elevated, String expectSha) throws Throwable {
        WinSandboxLauncher l = new WinSandboxLauncher(grantsFile, root);
        String cap = l.parentListSid();
        // As administrator, backups go next to the admin-only copy of the helper, where other programs can't change them.
        Path backups = elevated && ownJar() != null ? ownJar().getParent().resolve("acl-backup") : grantsFile.getParent().resolve("acl-backup");
        StringBuilder b = new StringBuilder();
        if (!ownJarSha().isEmpty()) b.append("Helper jar SHA-256: ").append(ownJarSha()).append("\n\n");
        switch (mode) {
            case "plan" -> {
                b.append("Entry added to each folder below (this folder only, not inherited):\n  ").append(ParentAcl.ace(cap))
                        .append("\n  = the VCC sandbox capability may list names, read attributes and pass through. It can't open files.\n\n");
                for (Path p : parents(root)) {
                    String now = ParentAcl.read(p);
                    b.append(p).append(ParentAcl.has(now, cap) ? "  (already has it)\n" : "\n")
                            .append("  now:   ").append(now).append('\n')
                            .append("  after: ").append(ParentAcl.withAce(now, cap)).append('\n');
                }
                b.append("\nUndo at any time: the same command with --parent-list revoke (removes exactly this entry).");
            }
            case "grant" -> {
                if (!elevated) throw new WorkbenchException("grant needs an administrator terminal (it changes C:\\ and C:\\Users).");
                checkElevatedCopy(expectSha);
                for (Path p : parents(root)) {
                    boolean ok = ParentAcl.grant(p, cap, backups);
                    b.append(ok ? "OK   " : "FAIL ").append(p).append('\n');
                }
                b.append("Originals saved in ").append(backups).append('.');
            }
            case "revoke" -> {
                if (elevated) checkElevatedCopy(expectSha); // an administrator run of a swapped jar is just as dangerous for undo
                for (Path p : parents(root)) {
                    try {
                        ParentAcl.revoke(p, cap);
                        b.append("removed ").append(p).append('\n');
                    } catch (Throwable t) {
                        b.append("couldn't remove ").append(p).append(" (").append(t.getMessage()).append(")").append(elevated ? "" : "; C:\\ and C:\\Users need an administrator terminal").append('\n');
                    }
                }
            }
            case "revoke-all" -> {
                // Its list of folders is a file any program running as Sean can edit, so never act on it as administrator.
                if (elevated) throw new WorkbenchException("--revoke-sandbox-grants doesn't need an administrator terminal and refuses to run in one. Use a normal terminal.");
                b.append("Removing every permission entry the VCC helper added (listed in ").append(l.grantsManifest()).append("):\n");
                b.append(l.revokeAllGrants());
                b.append("Sandboxes get their entries back automatically the next time they start. C:\\ and C:\\Users are not in this list; use --parent-list revoke for those.");
            }
            default -> throw new WorkbenchException("--parent-list takes plan, grant or revoke.");
        }
        return b.toString();
    }
}
