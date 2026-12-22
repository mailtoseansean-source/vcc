package dev.valeria.vcc.workbench.win;

import dev.valeria.vcc.workbench.WorkbenchException;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The one-time setup for the folders above VCC (C:\, C:\Users and the home folder), as a command he runs himself in an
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
        if (jar == null) throw new WorkbenchException("This must run from the helper jar.");
        String why = elevatedProblem(jar.toRealPath(), Path.of(System.getProperty("java.home")).toRealPath(), programFiles().toRealPath(), System.getenv(),
                java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments(), ownJarSha(), expectSha);
        if (why == null) why = copyProblem(jar.toRealPath());
        if (why != null) throw new WorkbenchException(why + " Nothing was changed.");
    }

    /** Why an ordinary program could change this copy of the helper (the jar or its folder), or null. */
    static String copyProblem(Path jar) throws Exception {
        for (Path p : List.of(jar.getParent(), jar)) {
            String why;
            try {
                why = dev.valeria.vcc.workbench.sandbox.AdminOnly.problem(ParentAcl.readWithOwner(p));
            } catch (Throwable t) {
                why = "its permissions couldn't be read: " + t.getMessage();
            }
            if (why != null) return p + " isn't protected: " + why + ".";
        }
        return null;
    }

    /**
     * Adds the entry to every folder, or to none: if one fails, the entries added by this run are taken out again.
     * Folders that already had it keep it.
     */
    static String grantAll(List<Path> folders, String cap, Path backups) throws WorkbenchException {
        StringBuilder b = new StringBuilder();
        List<Path> changed = new ArrayList<>();
        for (Path p : folders) {
            try {
                if (ParentAcl.has(ParentAcl.read(p), cap)) {
                    b.append("OK   ").append(p).append(" (already had it)\n");
                    continue;
                }
                changed.add(p);
                if (!ParentAcl.grant(p, cap, backups)) throw new WorkbenchException("Windows doesn't let this account change it");
                b.append("OK   ").append(p).append('\n');
            } catch (Throwable t) {
                b.append("FAIL ").append(p).append(": ").append(t.getMessage()).append("\nStopped. Taking out what this run added:\n");
                boolean clean = true;
                for (Path c : changed.reversed()) {
                    try {
                        if (!ParentAcl.has(ParentAcl.read(c), cap)) continue;
                        ParentAcl.revoke(c, cap, backups);
                        b.append("  removed ").append(c).append('\n');
                    } catch (Throwable u) {
                        clean = false;
                        b.append("  COULDN'T REMOVE ").append(c).append(": ").append(u.getMessage()).append('\n');
                    }
                }
                b.append(clean ? "Nothing from this run is left. Sandboxed builds and servers stay refused." : "Run the undo command, then the plan command to see what is left.");
                throw new WorkbenchException(b.toString());
            }
        }
        return b.toString();
    }

    /**
     * Takes the entry out of every folder, then compares each folder with the permissions saved before the entry was
     * added. A difference is reported, never overwritten: something else (Windows Update, Sean) changed it since.
     */
    static String revokeAll(List<Path> folders, String cap, Path backups) throws WorkbenchException {
        StringBuilder b = new StringBuilder();
        boolean ok = true;
        for (Path p : folders) {
            try {
                ParentAcl.Saved was = ParentAcl.original(p, cap, backups);
                boolean had = ParentAcl.has(ParentAcl.read(p), cap);
                ParentAcl.revoke(p, cap, backups);
                String now = ParentAcl.read(p);
                b.append(had ? "removed      " : "wasn't there ").append(p);
                if (was == null) {
                    ok &= !had;
                    b.append(": no permissions from before the change are saved in ").append(backups).append(", so there is nothing to compare with\n");
                } else if (now.equalsIgnoreCase(was.sddl())) {
                    b.append(": matches the original saved in ").append(was.file().getFileName()).append('\n');
                } else {
                    ok = false;
                    b.append(": the VCC entry is gone, but the rest DIFFERS from the original saved in ").append(was.file().getFileName())
                            .append(". Something else changed it since, so it was left alone.\n  original: ").append(was.sddl()).append("\n  now:      ").append(now).append('\n');
                }
            } catch (Throwable t) {
                ok = false;
                b.append("COULDN'T REMOVE ").append(p).append(": ").append(t.getMessage()).append('\n');
            }
        }
        if (!ok) throw new WorkbenchException(b.append("Undo is not fully confirmed: see the lines above.").toString());
        return b.append("Undo confirmed.").toString();
    }

    /** Program Files as Windows itself reports it (an environment variable could be changed). */
    static Path programFiles() throws Exception {
        try {
            return Win32.programFiles();
        } catch (Throwable t) {
            throw new WorkbenchException("Couldn't ask Windows where Program Files is: " + t);
        }
    }

    /** Why this run must not act as administrator, or null. */
    static String elevatedProblem(Path jar, Path javaHome, Path pf, java.util.Map<String, String> env, List<String> jvmArgs, String sha, String expectSha) {
        if (!jar.startsWith(pf)) return "As administrator this only runs from a copy of the helper under " + pf + " (only administrators can change files there). This one is at " + jar + ".";
        // The Java that runs this must be admin-only too, and nothing may load extra code into it before main().
        if (!javaHome.startsWith(pf)) return "As administrator, use a Java installed under " + pf + ", not " + javaHome + ".";
        for (var e : env.entrySet()) {
            String k = e.getKey().toUpperCase(java.util.Locale.ROOT);
            if (List.of("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS", "CLASSPATH").contains(k) && !e.getValue().isBlank()) {
                return "The environment variable " + k + " is set, so other code could run inside this administrator command. "
                        + "In PowerShell run: Remove-Item Env:" + k + "   and try again.";
            }
        }
        for (String arg : jvmArgs) {
            String l = arg.toLowerCase(java.util.Locale.ROOT);
            if (l.startsWith("-javaagent") || l.startsWith("-agentlib") || l.startsWith("-agentpath") || l.startsWith("-xbootclasspath")
                    || l.startsWith("--patch-module") || l.startsWith("-djava.system.class.loader")) {
                return "Java was started with " + arg + ", which can run other code. Run it without that.";
            }
        }
        if (expectSha == null || !sha.equalsIgnoreCase(expectSha.strip())) {
            return "The helper jar's SHA-256 is " + sha + ", which doesn't match --expect-sha256 " + expectSha + ".";
        }
        return null;
    }

    /** Where the admin copy goes. */
    static Path adminCopy() throws Exception {
        Path jar = ownJar();
        return programFiles().resolve("VCC Workbench").resolve(jar == null ? "vcc-workbench.jar" : jar.getFileName().toString());
    }

    /** A full command for PowerShell (the usual Windows 11 terminal; "&" runs a quoted path). */
    static String command(Path root, Path jar, String mode) throws Exception {
        String sha = ownJarSha().isEmpty() ? "<checksum>" : ownJarSha();
        return "& \"" + Path.of(System.getProperty("java.home"), "bin", "java.exe") + "\" -jar \"" + jar + "\" --root \"" + root + "\" --parent-list " + mode
                + (mode.equals("plan") ? "" : " --expect-sha256 " + sha);
    }

    static String command(Path root, String mode) throws Exception {
        Path jar = ownJar();
        return command(root, jar == null ? Path.of("vcc-workbench.jar") : jar, mode);
    }

    /** The exact steps for Sean, for PowerShell. */
    static String steps(Path root) throws Exception {
        Path copy = adminCopy();
        return "  See exactly what changes (changes nothing, normal PowerShell):\n    " + command(root, "plan") + "\n"
                + "  Apply, in PowerShell opened as administrator, one step at a time:\n"
                + "    1. New-Item -ItemType Directory -Force \"" + copy.getParent() + "\"; Copy-Item \"" + (ownJar() == null ? "vcc-workbench.jar" : ownJar()) + "\" \"" + copy + "\"\n"
                + "    2. certutil -hashfile \"" + copy + "\" SHA256      (compare with the checksum you were given, not with this text)\n"
                + "    3. " + command(root, copy, "grant") + "\n"
                + "  Undo, in PowerShell opened as administrator:\n    " + command(root, copy, "revoke") + "\n"
                + "  Apply changes every folder or none. Undo compares each folder with the permissions saved before the change.";
    }

    /** What Main calls: asks Windows whether this is an administrator run, does the one thing, and returns its report. */
    public static String runCommand(String mode, Path root, Path grantsFile, String expectSha) throws Throwable {
        return run(mode, root, grantsFile, Win32.elevated(), expectSha);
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
                b.append('\n').append(steps(root)).append("\nUndo removes exactly this entry; other permission changes made since are kept.");
            }
            case "grant" -> {
                if (!elevated) throw new WorkbenchException("grant needs an administrator terminal (it changes C:\\ and C:\\Users).");
                checkElevatedCopy(expectSha);
                b.append(grantAll(parents(root), cap, backups));
                b.append("Originals saved in ").append(backups).append('.');
            }
            case "revoke" -> {
                if (elevated) checkElevatedCopy(expectSha); // an administrator run of a swapped jar is just as dangerous for undo
                b.append(revokeAll(parents(root), cap, backups));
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
