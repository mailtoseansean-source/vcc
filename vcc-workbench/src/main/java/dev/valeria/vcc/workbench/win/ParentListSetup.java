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

    public static String run(String mode, Path root, Path grantsFile, boolean elevated) throws Throwable {
        WinSandboxLauncher l = new WinSandboxLauncher(grantsFile, root);
        String cap = l.parentListSid();
        Path backups = grantsFile.getParent().resolve("acl-backup");
        StringBuilder b = new StringBuilder();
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
                for (Path p : parents(root)) {
                    boolean ok = ParentAcl.grant(p, cap, backups);
                    b.append(ok ? "OK   " : "FAIL ").append(p).append('\n');
                }
                b.append("Originals saved in ").append(backups).append('.');
            }
            case "revoke" -> {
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
                b.append("Removing every permission entry the VCC helper added (listed in ").append(l.grantsManifest()).append("):\n");
                b.append(l.revokeAllGrants());
                b.append("Sandboxes get their entries back automatically the next time they start. C:\\ and C:\\Users are not in this list; use --parent-list revoke for those.");
            }
            default -> throw new WorkbenchException("--parent-list takes plan, grant or revoke.");
        }
        return b.toString();
    }
}
